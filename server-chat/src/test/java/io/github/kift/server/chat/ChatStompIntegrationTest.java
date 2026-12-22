package io.github.kift.server.chat;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.domain.chat.entity.ChatEntity;
import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.chat.entity.SanctionType;
import io.github.kift.domain.chat.repository.ChatRepository;
import io.github.kift.domain.chat.repository.ChatSanctionRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestModerationConfig.class)
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:\\d+/kift_v4_test")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_REDIS_PORT", matches = "(?!6379$)\\d+")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_INSTANCE", matches = "[a-f0-9]{32}")
class ChatStompIntegrationTest {

    private static final String EMAIL = "legacy@example.test";
    private static final String TOPIC = "/topic/chat";
    private static final String ERRORS = "/user/queue/errors";

    @LocalServerPort int port;
    @Autowired JWTUtil jwt;
    @Autowired UserRepository users;
    @Autowired ChatRepository evidence;
    @Autowired ChatSanctionRepository sanctions;
    @Autowired StringRedisTemplate redis;
    @Autowired DataSource dataSource;
    @Autowired JsonMapper mapper;
    @Autowired ChatHistoryRepository history;
    @Autowired SimpleBrokerMessageHandler broker;
    @Autowired SimpUserRegistry userRegistry;

    @DynamicPropertySource
    static void isolatedServices(DynamicPropertyRegistry registry) {
        TestModerationConfig.enable(registry);
    }

    @Test
    void 서로_다른_두_서버의_동일_회원_세션은_동시_전송_중_열_건만_공개한다() throws Exception {
        IsolatedChatServices.verifyRedis(redis);
        IsolatedChatServices.verifyMySql(dataSource);
        var user = users.findByEmailAndDeletedFalse(EMAIL).orElseThrow();
        String token = jwt.createAccessToken(EMAIL, "Fixture", "stale nickname", "ADMIN");
        redis.delete(List.of("chat:history:global", "chat:rate-limit:" + user.getId()));

        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        BlockingQueue<JsonNode> firstMessages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> secondMessages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> firstVisibility = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> secondVisibility = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> errors = new LinkedBlockingQueue<>();

        try (var second = new SpringApplicationBuilder(ChatApplication.class).run(
                "--server.port=0",
                "--chat.moderation.enabled=false",
                "--spring.jpa.hibernate.ddl-auto=validate",
                "--spring.datasource.jdbc-url=" + System.getenv("KIFT_TEST_MYSQL_URL"),
                "--spring.datasource.username=root", "--spring.datasource.password=",
                "--spring.data.redis.port=" + System.getenv("KIFT_TEST_REDIS_PORT"),
                "--kift.jwt.secret-key=" + Base64.getEncoder().encodeToString(new byte[32]))) {
            int secondPort = second.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            IsolatedChatServices.verifyRedis(second.getBean(StringRedisTemplate.class));
            IsolatedChatServices.verifyMySql(second.getBean(DataSource.class));
            var secondBroker = second.getBean(SimpleBrokerMessageHandler.class);
            List<StompSession> sessions = new ArrayList<>();
            try {
                var firstSender = connect(client, port, token, sessions);
                var secondSender = connect(client, secondPort, token, sessions);
                var firstReader = connect(client, port, null, sessions);
                var secondReader = connect(client, secondPort, null, sessions);
                firstSender.subscribe(ERRORS, collect(errors));
                secondSender.subscribe(ERRORS, collect(errors));
                firstReader.subscribe(TOPIC, collect(firstMessages));
                secondReader.subscribe(TOPIC, collect(secondMessages));
                firstReader.subscribe(ChatVisibilityEvent.DESTINATION, collect(firstVisibility));
                secondReader.subscribe(ChatVisibilityEvent.DESTINATION, collect(secondVisibility));
                await().atMost(Duration.ofSeconds(5)).until(() -> hasSubscriber(broker, TOPIC)
                        && hasSubscriber(secondBroker, TOPIC) && hasErrorSubscriber(userRegistry, broker, EMAIL)
                        && hasErrorSubscriber(second.getBean(SimpUserRegistry.class), secondBroker, EMAIL)
                        && hasSubscriber(broker, ChatVisibilityEvent.DESTINATION)
                        && hasSubscriber(secondBroker, ChatVisibilityEvent.DESTINATION));

                CountDownLatch start = new CountDownLatch(1);
                try (var executor = Executors.newFixedThreadPool(2)) {
                    var first = executor.submit(() -> sendBatch(start, firstSender, 0));
                    var other = executor.submit(() -> sendBatch(start, secondSender, 8));
                    start.countDown();
                    first.get(5, TimeUnit.SECONDS);
                    other.get(5, TimeUnit.SECONDS);
                }

                List<JsonNode> publicMessages = receive(firstMessages, 10);
                assertThat(receive(secondMessages, 10)).containsExactlyElementsOf(publicMessages);
                assertThat(receive(errors, 6)).extracting(error -> error.path("code").asText())
                        .containsExactlyInAnyOrder("CHAT_RATE_LIMITED", "CHAT_SANCTIONED", "CHAT_SANCTIONED",
                                "CHAT_SANCTIONED", "CHAT_SANCTIONED", "CHAT_SANCTIONED");
                var sanctionsAfterSpam = sanctions.findByEvidenceUserId(user.getId());
                assertThat(sanctionsAfterSpam).hasSize(1);
                long automaticWarning = sanctionsAfterSpam.getFirst().getId();
                assertThat(publicMessages).allSatisfy(message -> {
                    assertThat(message.has("userId")).isFalse();
                    assertThat(message.path("nickname").asText()).isEqualTo(user.getNickname());
                    assertThat(message.path("role").asText()).isEqualTo("USER");
                    assertThat(message.has("messageType")).isFalse();
                    assertThat(history.findStoredMessage(message.path("chatId").asText())).hasValueSatisfying(original ->
                            assertThat(original.userId()).isEqualTo(user.getId()));
                });
                assertThat(firstMessages).isEmpty();
                assertThat(secondMessages).isEmpty();

                try (HttpClient http = HttpClient.newHttpClient()) {
                    HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/chats")).build();
                    HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(StreamSupport.stream(mapper.readTree(response.body()).path("data").spliterator(), false).toList())
                            .containsExactlyElementsOf(publicMessages);

                    var admin = users.saveAndFlush(UserEntity.createAdmin("stomp-admin@example.test", "fixture",
                            "Admin", "StompAdmin", "01000007453"));
                    String adminToken = jwt.createAccessToken(admin.getEmail(), admin.getName(), admin.getNickname(), "ADMIN");
                    String hiddenId = publicMessages.getFirst().path("chatId").asText();
                    String selected = "/messages/" + hiddenId;
                    assertThat(adminPost(http, secondPort, selected + "/hide", adminToken, null).statusCode()).isEqualTo(200);
                    var hideEvent = receive(firstVisibility, 1).getFirst();
                    assertThat(receive(secondVisibility, 1)).containsExactly(hideEvent);
                    assertThat(hideEvent.path("eventType").asText()).isEqualTo(ChatVisibilityEvent.CHAT_HIDDEN);
                    assertThat(hideEvent.path("chatId").asText()).isEqualTo(hiddenId);
                    assertThat(hideEvent.has("userId")).isFalse();
                    assertThat(history.findStoredMessage(hiddenId)).isPresent();
                    assertThat(history.findRecent(200)).noneMatch(message -> message.getChatId().equals(hiddenId));

                    assertThat(adminPost(http, secondPort, "/notices", adminToken, "{\"content\":\"Maintenance\"}")
                            .statusCode()).isEqualTo(404);
                    var adminSender = connect(client, secondPort, adminToken, sessions);
                    sendChat(adminSender, "Maintenance");
                    var announcement = receive(firstMessages, 1).getFirst();
                    assertThat(receive(secondMessages, 1)).containsExactly(announcement);
                    assertThat(announcement.path("content").asText()).isEqualTo("Maintenance");
                    assertThat(announcement.path("role").asText()).isEqualTo("ADMIN");
                    assertThat(announcement.has("messageType")).isFalse();
                    assertThat(announcement.has("userId")).isFalse();

                    String adminChatId = announcement.path("chatId").asText();
                    assertThat(adminPost(http, port, "/messages/" + adminChatId + "/hide", adminToken, null)
                            .statusCode()).isEqualTo(200);
                    var hiddenAdmin = receive(firstVisibility, 1).getFirst();
                    assertThat(receive(secondVisibility, 1)).containsExactly(hiddenAdmin);
                    assertThat(hiddenAdmin.path("chatId").asText()).isEqualTo(adminChatId);
                    assertThat(hiddenAdmin.path("eventType").asText()).isEqualTo(ChatVisibilityEvent.CHAT_HIDDEN);
                    assertThat(history.findRecent(200)).noneMatch(message -> message.getChatId().equals(adminChatId));
                    assertThat(history.findStoredMessage(adminChatId)).isPresent();
                    assertThat(evidence.findByChatId(adminChatId)).isEmpty();
                    assertThat(sanctions.findByEvidenceUserId(admin.getId())).isEmpty();

                    var banResult = adminPost(http, secondPort, selected + "/bans", adminToken, "{\"reason\":\"SPAM\"}");
                    assertThat(banResult.statusCode()).isEqualTo(200);
                    long banId = mapper.readTree(banResult.body()).path("data").path("id").asLong();
                    sendChat(firstSender, "after ban, first server");
                    sendChat(secondSender, "after ban, second server");
                    assertThat(receive(errors, 2)).allSatisfy(error -> {
                        assertThat(error.path("code").asText()).isEqualTo("CHAT_SANCTIONED");
                        assertThat(error.path("sanctionType").asText()).isEqualTo("BAN");
                    });
                    assertThat(firstMessages).isEmpty();
                    assertThat(secondMessages).isEmpty();

                    assertThat(adminPost(http, port, "/sanctions/" + banId + "/revoke", adminToken, null)
                            .statusCode()).isEqualTo(200);
                    assertThat(adminPost(http, port, "/sanctions/" + automaticWarning + "/revoke", adminToken, null)
                            .statusCode()).isEqualTo(200);
                    await().atMost(Duration.ofSeconds(6)).until(() -> !redis.hasKey("chat:rate-limit:" + user.getId()));
                    sendChat(firstSender, "after revoke, first server");
                    sendChat(secondSender, "after revoke, second server");
                    var restored = receive(firstMessages, 2);
                    assertThat(restored).extracting(message -> message.path("content").asText())
                            .containsExactlyInAnyOrder("after revoke, first server", "after revoke, second server");
                    assertThat(receive(secondMessages, 2)).containsExactlyElementsOf(restored);
                }
            } finally {
                sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
            }
        } finally {
            client.stop();
        }
    }

    @Test
    void 관리자_SEND는_도배와_기존_제재를_건너뛰고_같은_세션에서_현재_권한과_탈퇴를_반영한다() throws Exception {
        IsolatedChatServices.verifyRedis(redis);
        IsolatedChatServices.verifyMySql(dataSource);
        UserEntity admin = users.saveAndFlush(UserEntity.createAdmin("stomp-policy@example.test", "fixture",
                "Admin", "PolicyAdmin", "01000007454"));
        var previousEvidence = evidence.saveAndFlush(ChatEntity.create(UUID.randomUUID().toString(),
                admin.getId(), "prior sanction evidence", admin.getNickname(), LocalDateTime.now()));
        var previousBan = sanctions.saveAndFlush(ChatSanctionEntity.create(
                previousEvidence.getId(), SanctionType.BAN, SanctionReason.SPAM, null));
        String token = jwt.createAccessToken(admin.getEmail(), admin.getName(), "stale nickname", "ADMIN");
        String rateKey = "chat:rate-limit:" + admin.getId();

        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        List<StompSession> sessions = new ArrayList<>();
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> errors = new LinkedBlockingQueue<>();
        try {
            var adminSession = connect(client, port, token, sessions);
            connect(client, port, null, sessions).subscribe(TOPIC, collect(messages));
            adminSession.subscribe(ERRORS, collect(errors));
            await().atMost(Duration.ofSeconds(5)).until(() -> hasSubscriber(broker, TOPIC)
                    && hasErrorSubscriber(userRegistry, broker, admin.getEmail()));

            assertThat(redis.hasKey(rateKey)).isFalse();
            IntStream.range(0, 12).forEach(index -> sendChat(adminSession, "admin message " + index));
            List<JsonNode> burst = receive(messages, 12);
            assertThat(burst).allSatisfy(message -> {
                assertThat(message.path("role").asText()).isEqualTo("ADMIN");
                assertThat(message.path("nickname").asText()).isEqualTo(admin.getNickname());
                assertThat(message.has("userId")).isFalse();
                assertThat(message.has("messageType")).isFalse();
                assertThat(evidence.findByChatId(message.path("chatId").asText())).isEmpty();
            });
            assertThat(errors).isEmpty();
            assertThat(redis.hasKey(rateKey)).isFalse();
            assertThat(sanctions.findByEvidenceUserId(admin.getId()))
                    .extracting(ChatSanctionEntity::getId).containsExactly(previousBan.getId());

            redis.opsForZSet().add(rateKey, "existing-attempt", 1);
            redis.expire(rateKey, Duration.ofMinutes(2));
            sendChat(adminSession, "key stays the same");
            assertThat(receive(messages, 1).getFirst().path("content").asText()).isEqualTo("key stays the same");
            assertThat(redis.opsForZSet().range(rateKey, 0, -1)).containsExactly("existing-attempt");
            assertThat(redis.getExpire(rateKey, TimeUnit.SECONDS)).isGreaterThan(5L);

            sendChat(adminSession, "x".repeat(256));
            assertThat(receive(errors, 1).getFirst().path("code").asText()).isEqualTo("VALIDATION_ERROR");
            sendPayload(adminSession, "{");
            assertThat(receive(errors, 1).getFirst().path("code").asText()).isEqualTo("INVALID_MESSAGE_FORMAT");

            ReflectionTestUtils.setField(admin, "role", UserRole.USER);
            users.saveAndFlush(admin);
            sendChat(adminSession, "demoted");
            assertThat(receive(errors, 1).getFirst().path("code").asText()).isEqualTo("CHAT_SANCTIONED");

            ReflectionTestUtils.setField(admin, "role", UserRole.ADMIN);
            users.saveAndFlush(admin);
            sendChat(adminSession, "promoted again");
            assertThat(receive(messages, 1).getFirst().path("role").asText()).isEqualTo("ADMIN");

            admin.withdraw();
            users.saveAndFlush(admin);
            sendChat(adminSession, "withdrawn");
            assertThat(receive(errors, 1).getFirst().path("code").asText()).isEqualTo("UNAUTHORIZED");
            assertThat(messages).isEmpty();
            assertThat(sanctions.findByEvidenceUserId(admin.getId()))
                    .extracting(ChatSanctionEntity::getId).containsExactly(previousBan.getId());
        } finally {
            sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
            client.stop();
        }
    }

    @Test
    void 욕설_판정_후_가림_이벤트를_방송하고_보낸_회원만_경고와_세번째_정지를_받는다() throws Exception {
        IsolatedChatServices.verifyRedis(redis);
        IsolatedChatServices.verifyMySql(dataSource);
        var user = users.saveAndFlush(UserEntity.create("abuse@example.test", "fixture",
                "회원", "AbuseTest", "01000007121"));
        String token = jwt.createAccessToken(user.getEmail(), user.getName(), user.getNickname(), "USER");
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        List<StompSession> sessions = new ArrayList<>();
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> notices = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> visibility = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> readerErrors = new LinkedBlockingQueue<>();
        try {
            var sender = connect(client, port, token, sessions);
            var reader = connect(client, port, null, sessions);
            sender.subscribe(ERRORS, collect(notices));
            reader.subscribe(ERRORS, collect(readerErrors));
            reader.subscribe(TOPIC, collect(messages));
            reader.subscribe(ChatVisibilityEvent.DESTINATION, collect(visibility));
            await().atMost(Duration.ofSeconds(5)).until(() -> hasSubscriber(broker, TOPIC)
                    && hasSubscriber(broker, ChatVisibilityEvent.DESTINATION)
                    && hasErrorSubscriber(userRegistry, broker, user.getEmail()));
            for (int i = 1; i <= 3; i++) {
                String content = i == 2 ? "쓰바로마 제제이야" : "씨발!";
                sendChat(sender, content);
                var chat = receive(messages, 1).getFirst();
                assertThat(chat.path("content").asText()).isEqualTo(content);
                assertThat(chat.has("userId")).isFalse();
                var event = receive(visibility, 1).getFirst();
                assertThat(event.path("eventType").asText()).isEqualTo(ChatVisibilityEvent.CHAT_MASKED);
                assertThat(event.path("chatId").asText()).isEqualTo(chat.path("chatId").asText());
                assertThat(history.findRecent(1).getFirst().getContent()).isEqualTo("****");
                var notice = receive(notices, 1).getFirst();
                assertThat(notice.path("code").asText()).isEqualTo(i < 3 ? "CHAT_WARNING" : "CHAT_SANCTIONED");
                assertThat(notice.path("warningCount").asInt()).isEqualTo(i);
                assertThat(notice.path("sanctionType").asText()).isEqualTo(i < 3 ? "WARNING" : "BAN");
                assertThat(notice.has("email")).isFalse();
                if (i < 3) {
                    sendChat(sender, "시발점이 어디예요?");
                    assertThat(receive(messages, 1).getFirst().path("content").asText()).isEqualTo("시발점이 어디예요?");
                }
            }
            sendChat(sender, "정지 후 전송");
            assertThat(receive(notices, 1).getFirst().path("code").asText()).isEqualTo("CHAT_SANCTIONED");
            assertThat(readerErrors).isEmpty();
            assertThat(messages).isEmpty();
        } finally {
            sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
            client.stop();
        }
    }

    private StompSession connect(WebSocketStompClient client, int port, String token, List<StompSession> sessions) throws Exception {
        StompHeaders headers = new StompHeaders();
        if (token != null) {
            headers.add("Authorization", "Bearer " + token);
        }
        var session = client.connectAsync("ws://127.0.0.1:" + port + "/ws/chat", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() {}).get(5, TimeUnit.SECONDS);
        sessions.add(session);
        return session;
    }

    private StompFrameHandler collect(BlockingQueue<JsonNode> messages) {
        return new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                messages.add(mapper.readTree((byte[]) payload));
            }
        };
    }

    private boolean hasErrorSubscriber(SimpUserRegistry registry, SimpleBrokerMessageHandler broker, String email) {
        var user = registry.getUser(email);
        return user != null && user.getSessions().stream()
                .anyMatch(session -> hasSubscriber(broker, "/queue/errors-user" + session.getId()));
    }

    private boolean hasSubscriber(SimpleBrokerMessageHandler broker, String destination) {
        var accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setDestination(destination);
        return !broker.getSubscriptionRegistry().findSubscriptions(
                MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders())).isEmpty();
    }

    private boolean sendBatch(CountDownLatch start, StompSession session, int offset) throws InterruptedException {
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent send did not start");
        }
        IntStream.range(offset, offset + 8).forEach(index -> sendChat(session, "chat " + index));
        return true;
    }

    private void sendChat(StompSession session, String content) {
        sendPayload(session, "{\"content\":\"" + content + "\"}");
    }

    private void sendPayload(StompSession session, String payload) {
        StompHeaders headers = new StompHeaders();
        headers.setDestination("/app/chat/send");
        headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
        session.send(headers, payload.getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> adminPost(HttpClient http, int port, String path, String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/admin/chats" + path))
                .header("Authorization", "Bearer " + token);
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return http.send(request.POST(body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private List<JsonNode> receive(BlockingQueue<JsonNode> queue, int count) throws InterruptedException {
        List<JsonNode> messages = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            JsonNode message = queue.poll(5, TimeUnit.SECONDS);
            assertThat(message).as("STOMP frame %s of %s", i + 1, count).isNotNull();
            messages.add(message);
        }
        return messages;
    }
}
