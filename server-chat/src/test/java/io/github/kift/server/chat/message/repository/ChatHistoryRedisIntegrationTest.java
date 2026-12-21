package io.github.kift.server.chat.message.repository;

import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.chat.IsolatedChatServices;
import io.github.kift.server.chat.exception.ChatPublishException;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.message.service.ChatHistoryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "KIFT_TEST_REDIS_PORT", matches = "(?!6379$)\\d+")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_INSTANCE", matches = "[a-f0-9]{32}")
class ChatHistoryRedisIntegrationTest {

    private static final String HISTORY = "chat:history:global";
    private static final int HISTORY_SIZE = 200;
    private static final int SENT_MESSAGES = HISTORY_SIZE + 1;

    @Test
    void 구독자가_사라져도_이미_저장된_채팅은_가려서_판별을_마친다() {
        withUnsubscribedHistory((history, id) -> {
            history.maskAndPublish(ChatVisibilityEvent.masked(id));
            assertThat(history.findRecent(1)).extracting(ChatMessageResponse::getContent).containsExactly("****");
        });
    }

    @Test
    void 발행에_실패한_채팅은_조회되지_않고_기존_채팅도_밀어내지_않는다() {
        withUnsubscribedHistory((history, id) -> {
            assertThatThrownBy(() -> history.saveAndPublish(
                    new ChatMessage("failed", 17L, "작성자", UserRole.USER, "실패", LocalDateTime.now())))
                    .isInstanceOf(ChatPublishException.class);
            assertThat(history.findRecent(1)).extracting(ChatMessageResponse::getChatId).containsExactly(id);
        });
    }

    private void withUnsubscribedHistory(BiConsumer<ChatHistoryRepository, String> check) {
        var config = new RedisStandaloneConfiguration("127.0.0.1", Integer.parseInt(System.getenv("KIFT_TEST_REDIS_PORT")));
        config.setDatabase(12);
        var factory = new LettuceConnectionFactory(config);
        factory.afterPropertiesSet();
        try {
            var redis = new StringRedisTemplate(factory);
            IsolatedChatServices.verifyRedis(redis);
            var mapper = JsonMapper.builder().build();
            var history = new ChatHistoryRepository(redis, mapper, 1, new ChannelTopic("empty:" + UUID.randomUUID()));
            var id = UUID.randomUUID().toString();
            redis.opsForList().rightPush(HISTORY, mapper.writeValueAsString(
                    new ChatMessage(id, 17L, "작성자", UserRole.USER, "기존", LocalDateTime.now())));
            check.accept(history, id);
        } finally {
            factory.destroy();
        }
    }

    @Test
    void 두_구독자는_공개_메시지를_순서대로_받고_Redis는_내부_메시지_이백_건만_보관한다() throws Exception {
        int port = Integer.parseInt(System.getenv("KIFT_TEST_REDIS_PORT"));
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration("127.0.0.1", port);
        configuration.setDatabase(12);
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        RedisMessageListenerContainer first = new RedisMessageListenerContainer();
        RedisMessageListenerContainer second = new RedisMessageListenerContainer();
        var firstExecutor = Executors.newSingleThreadExecutor();
        var secondExecutor = Executors.newSingleThreadExecutor();
        StringRedisTemplate redis = new StringRedisTemplate(factory);
        ChannelTopic topic = new ChannelTopic("kift-test:" + UUID.randomUUID());
        JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
        try {
            var firstMessages = subscribe(first, factory, topic, firstExecutor);
            var secondMessages = subscribe(second, factory, topic, secondExecutor);
            ChatHistoryRepository history = new ChatHistoryRepository(redis, mapper, HISTORY_SIZE, topic);
            ChatHistoryService service = new ChatHistoryService(history, 30, HISTORY_SIZE, 24);
            LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
            List<String> sentIds = new ArrayList<>();

            IsolatedChatServices.verifyRedis(redis);
            redis.delete(HISTORY);
            for (int i = 0; i < SENT_MESSAGES; i++) {
                String id = UUID.randomUUID().toString();
                sentIds.add(id);
                LocalDateTime sentAt = i == HISTORY_SIZE - 5 ? now.minusHours(25) : now;
                history.saveAndPublish(new ChatMessage(id, 17L, "작성자", UserRole.ADMIN,
                        "메시지", sentAt));
            }

            assertThat(readPublicIds(firstMessages, mapper)).containsExactlyElementsOf(sentIds);
            assertThat(readPublicIds(secondMessages, mapper)).containsExactlyElementsOf(sentIds);
            assertThat(redis.opsForList().size(HISTORY)).isEqualTo((long) HISTORY_SIZE);
            assertThat(redis.getExpire(HISTORY)).isEqualTo(-1L);
            assertThat(redis.keys("chat:original:*")).isEmpty();
            assertThat(redis.opsForList().index(HISTORY, -1)).contains("\"userId\":17").doesNotContain("messageType");
            assertThat(history.findRecent(SENT_MESSAGES)).extracting(ChatMessageResponse::getChatId)
                    .containsExactlyElementsOf(sentIds.subList(1, SENT_MESSAGES));
            assertThat(service.getRecentMessages()).hasSize(30).extracting(ChatMessageResponse::getChatId)
                    .doesNotContain(sentIds.get(HISTORY_SIZE - 5));
            assertThat(history.findStoredMessage(sentIds.getFirst())).isEmpty();
            assertThat(history.findStoredMessage(sentIds.getLast())).hasValueSatisfying(original -> {
                assertThat(original.userId()).isEqualTo(17L);
                assertThat(original.role()).isEqualTo(UserRole.ADMIN);
            });
            redis.opsForList().rightPush(HISTORY, """
                    {"chatId":"legacy","nickname":"기존","content":"채팅","createdAt":"2026-12-04T12:00:00","messageType":"CHAT"}
                    """);
            ChatMessageResponse legacy = history.findRecent(1).getFirst();
            assertThat(legacy.getChatId()).isEqualTo("legacy");
            assertThat(legacy.getRole()).isEqualTo(UserRole.USER);
            assertThat(history.findStoredMessage("legacy")).hasValueSatisfying(message -> assertThat(message.userId()).isNull());
            assertThat(mapper.writeValueAsString(legacy)).doesNotContain("messageType", "userId");
            assertThat(mapper.readValue("""
                    {"chatId":"legacy-pubsub","nickname":"관리자","content":"notified","createdAt":"2026-12-04T12:00:00",
                     "role":"ADMIN","messageType":"NOTICE"}
                    """, ChatMessageResponse.class).getRole()).isEqualTo(UserRole.ADMIN);
        } finally {
            first.destroy();
            second.destroy();
            firstExecutor.close();
            secondExecutor.close();
            factory.destroy();
        }
    }

    private BlockingQueue<String> subscribe(RedisMessageListenerContainer container, LettuceConnectionFactory factory,
                                            ChannelTopic topic, Executor executor) {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        container.setConnectionFactory(factory);
        container.setTaskExecutor(executor);
        container.addMessageListener((message, pattern) -> messages.add(new String(message.getBody(), StandardCharsets.UTF_8)), topic);
        container.afterPropertiesSet();
        container.start();
        return messages;
    }

    private List<String> readPublicIds(BlockingQueue<String> messages, JsonMapper mapper) throws InterruptedException {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < SENT_MESSAGES; i++) {
            String json = messages.poll(5, TimeUnit.SECONDS);
            assertThat(json).isNotNull().doesNotContain("userId", "messageType");
            ids.add(mapper.readValue(json, ChatMessageResponse.class).getChatId());
        }
        return ids;
    }
}
