package io.github.kift.server.chat.message.repository;

import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import io.github.kift.server.chat.message.dto.MessageType;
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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "KIFT_TEST_REDIS_PORT", matches = "(?!6379$)\\d+")
class ChatHistoryRedisIntegrationTest {

    @Test
    void 두_구독자는_같은_순서로_공개_메시지를_받고_원본은_별도로_보관한다() throws Exception {
        int port = Integer.parseInt(System.getenv("KIFT_TEST_REDIS_PORT"));
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration("127.0.0.1", port);
        configuration.setDatabase(12);
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        RedisMessageListenerContainer first = new RedisMessageListenerContainer();
        RedisMessageListenerContainer second = new RedisMessageListenerContainer();
        StringRedisTemplate redis = new StringRedisTemplate(factory);
        ChannelTopic topic = new ChannelTopic("kift-test:" + UUID.randomUUID());
        JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
        try {
            var firstMessages = subscribe(first, factory, topic);
            var secondMessages = subscribe(second, factory, topic);
            ChatHistoryRepository history = new ChatHistoryRepository(redis, mapper, 100, topic);
            ChatHistoryService service = new ChatHistoryService(history, 30, 100, 24);
            LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
            List<String> sentIds = new ArrayList<>();

            redis.delete("chat:history:global");
            for (int i = 0; i < 101; i++) {
                String id = UUID.randomUUID().toString();
                sentIds.add(id);
                LocalDateTime sentAt = i == 95 ? now.minusHours(25) : now;
                history.saveAndPublish(new ChatMessage(id, 17L, "작성자", UserRole.ADMIN, MessageType.CHAT,
                        "메시지", sentAt));
            }

            assertThat(readPublicIds(firstMessages, mapper)).containsExactlyElementsOf(sentIds);
            assertThat(readPublicIds(secondMessages, mapper)).containsExactlyElementsOf(sentIds);
            assertThat(history.findRecent(200)).extracting(ChatMessageResponse::getChatId)
                    .containsExactlyElementsOf(sentIds.subList(1, 101));
            assertThat(service.getRecentMessages()).hasSize(30).extracting(ChatMessageResponse::getChatId)
                    .doesNotContain(sentIds.get(95));
            String firstId = sentIds.getFirst();
            assertThat(history.findOriginal(firstId)).hasValueSatisfying(original -> {
                assertThat(original.userId()).isEqualTo(17L);
                assertThat(original.role()).isEqualTo(UserRole.ADMIN);
            });
            assertThat(redis.getExpire("chat:original:" + firstId)).isBetween(86_370L, 86_400L);
            redis.opsForList().rightPush("chat:history:global", """
                    {"chatId":"legacy","nickname":"기존","content":"채팅","createdAt":"2026-12-04T12:00:00"}
                    """);
            ChatMessageResponse legacy = history.findRecent(1).getFirst();
            assertThat(legacy.getMessageType()).isEqualTo(MessageType.CHAT);
            assertThat(legacy.getRole()).isEqualTo(UserRole.USER);
        } finally {
            first.destroy();
            second.destroy();
            factory.destroy();
        }
    }

    private BlockingQueue<String> subscribe(RedisMessageListenerContainer container, LettuceConnectionFactory factory,
                                            ChannelTopic topic) {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        container.setConnectionFactory(factory);
        container.addMessageListener((message, pattern) -> messages.add(new String(message.getBody(), StandardCharsets.UTF_8)), topic);
        container.afterPropertiesSet();
        container.start();
        return messages;
    }

    private List<String> readPublicIds(BlockingQueue<String> messages, JsonMapper mapper) throws InterruptedException {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            String json = messages.poll(5, TimeUnit.SECONDS);
            assertThat(json).isNotNull().doesNotContain("userId");
            ids.add(mapper.readValue(json, ChatMessageResponse.class).getChatId());
        }
        return ids;
    }
}
