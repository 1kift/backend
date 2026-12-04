package io.github.kift.server.chat;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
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
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:\\d+/kift_v4_test")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_REDIS_PORT", matches = "(?!6379$)\\d+")
class ChatStompIntegrationTest {

    private static final String EMAIL = "legacy@example.test";
    private static final String TOPIC = "/topic/chat";
    private static final String ERRORS = "/user/queue/errors";

    @LocalServerPort int port;
    @Autowired JWTUtil jwt;
    @Autowired UserRepository users;
    @Autowired StringRedisTemplate redis;
    @Autowired JsonMapper mapper;
    @Autowired ChatHistoryRepository history;
    @Autowired SimpleBrokerMessageHandler broker;
    @Autowired SimpUserRegistry userRegistry;

    @DynamicPropertySource
    static void isolatedServices(DynamicPropertyRegistry registry) {
        ChatJpaIntegrationTest.isolatedServices(registry);
    }

    @Test
    void 서로_다른_두_서버의_동일_회원_세션은_동시_전송_중_열_건만_공개한다() throws Exception {
        var user = users.findByEmailAndDeletedFalse(EMAIL).orElseThrow();
        String token = jwt.createAccessToken(EMAIL, "Fixture", "stale nickname", "ADMIN");
        redis.delete(List.of("chat:history:global", "chat:rate-limit:" + user.getId()));

        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        BlockingQueue<JsonNode> firstMessages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> secondMessages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> errors = new LinkedBlockingQueue<>();

        try (var second = new SpringApplicationBuilder(ChatApplication.class).run(
                "--server.port=0",
                "--spring.datasource.jdbc-url=" + System.getenv("KIFT_TEST_MYSQL_URL"),
                "--spring.datasource.username=root", "--spring.datasource.password=",
                "--spring.data.redis.port=" + System.getenv("KIFT_TEST_REDIS_PORT"),
                "--kift.jwt.secret-key=" + Base64.getEncoder().encodeToString(new byte[32]))) {
            int secondPort = second.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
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
                await().atMost(Duration.ofSeconds(5)).until(() -> hasSubscriber(broker, TOPIC)
                        && hasSubscriber(secondBroker, TOPIC) && hasErrorSubscriber(userRegistry, broker)
                        && hasErrorSubscriber(second.getBean(SimpUserRegistry.class), secondBroker));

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
                assertThat(receive(errors, 6)).allSatisfy(error ->
                        assertThat(error.path("code").asText()).isEqualTo("CHAT_RATE_LIMITED"));
                assertThat(publicMessages).allSatisfy(message -> {
                    assertThat(message.has("userId")).isFalse();
                    assertThat(message.path("nickname").asText()).isEqualTo(user.getNickname());
                    assertThat(message.path("role").asText()).isEqualTo("USER");
                    assertThat(message.path("messageType").asText()).isEqualTo("CHAT");
                    assertThat(history.findOriginal(message.path("chatId").asText())).hasValueSatisfying(original ->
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
                }
            } finally {
                sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
            }
        } finally {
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

    private boolean hasErrorSubscriber(SimpUserRegistry registry, SimpleBrokerMessageHandler broker) {
        var user = registry.getUser(EMAIL);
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
        IntStream.range(offset, offset + 8).forEach(index -> {
            StompHeaders headers = new StompHeaders();
            headers.setDestination("/app/chat/send");
            headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
            session.send(headers, ("{\"content\":\"chat " + index + "\"}").getBytes(StandardCharsets.UTF_8));
        });
        return true;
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
