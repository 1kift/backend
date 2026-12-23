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
import io.github.kift.server.chat.exception.ChatRateLimitUnavailableException;
import io.github.kift.server.chat.exception.ChatRateLimitedException;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.message.service.ChatService;
import io.github.kift.server.chat.moderation.ChatSanctionService;
import io.github.kift.server.chat.moderation.ChatModerationWorker;
import io.github.kift.server.chat.moderation.redis.ModerationStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestModerationConfig.class)
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:\\d+/kift_v4_test")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_REDIS_PORT", matches = "(?!6379$)\\d+")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_INSTANCE", matches = "[a-f0-9]{32}")
class ChatModerationIntegrationTest {

    private static final String ADMIN = "/api/v1/admin/chats";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final AtomicInteger IDS = new AtomicInteger(100);

    @LocalServerPort int port;
    @Autowired JWTUtil jwt;
    @Autowired UserRepository users;
    @Autowired ChatRepository evidence;
    @Autowired ChatSanctionRepository sanctions;
    @Autowired ChatSanctionService moderation;
    @Autowired ChatService send;
    @Autowired ChatHistoryRepository history;
    @Autowired StringRedisTemplate redis;
    @Autowired DataSource dataSource;
    @Autowired JsonMapper json;
    @Autowired TestClock clock;
    @Autowired ModerationStream stream;
    @Autowired ChatModerationWorker worker;

    @DynamicPropertySource
    static void isolatedServices(DynamicPropertyRegistry registry) {
        TestModerationConfig.enable(registry);
    }

    @BeforeEach
    void before() {
        IsolatedChatServices.verifyRedis(redis);
        IsolatedChatServices.verifyMySql(dataSource);
        clock.set(LocalDateTime.of(2026, 12, 4, 23, 58, 30));
    }

    @Test
    void 실제_ADMIN만_제재하며_증거_조회와_감사_해제_기록을_남긴다() throws Exception {
        UserEntity admin = member(true);
        UserEntity sender = member(false);
        String adminToken = token(admin, "USER");
        String fakeAdmin = token(sender, "ADMIN");
        ChatMessage target = publish(sender);
        String banPath = ADMIN + "/messages/" + target.chatId() + "/bans";

        try (var http = HttpClient.newHttpClient()) {
            assertThat(request(http, "GET", ADMIN + "/sanctions", null, null).statusCode()).isEqualTo(401);
            assertThat(request(http, "GET", ADMIN + "/sanctions", jwt.createRefreshToken(admin.getEmail()), null)
                    .statusCode()).isEqualTo(401);
            assertThat(request(http, "POST", banPath, fakeAdmin, "{\"reason\":\"ABUSE\"}").statusCode()).isEqualTo(403);
            assertThat(request(http, "POST", banPath, adminToken, "{}").statusCode()).isEqualTo(400);
            assertThat(request(http, "POST", ADMIN + "/messages/" + UUID.randomUUID() + "/bans",
                    adminToken, "{\"reason\":\"ABUSE\"}").statusCode()).isEqualTo(404);
            var ban = successful(request(http, "POST", banPath, adminToken, "{\"reason\":\"ABUSE\"}"));
            long sanctionId = ban.path("id").asLong();
            assertThat(ban.path("createdBy").asLong()).isEqualTo(admin.getId());
            assertThat(ban.path("sanctionType").asText()).isEqualTo("BAN");
            assertThat(ban.path("expiresAt").isNull()).isTrue();
            assertThat(ban.has("userId")).isFalse();
            assertThat(successful(request(http, "POST", banPath, adminToken, "{\"reason\":\"ABUSE\"}"))
                    .path("id").asLong()).isEqualTo(sanctionId);
            assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(1);
            assertThat(evidence.findByChatId(target.chatId())).hasValueSatisfying(chat ->
                    assertThat(chat.getCreatedBy()).isEqualTo(admin.getId()));
            assertDenied(sender, "CHAT_SANCTIONED", SanctionType.BAN);

            String listPath = ADMIN + "/sanctions?userId=" + sender.getId();
            var active = successful(request(http, "GET", listPath, adminToken, null));
            assertThat(active.path("totalElements").asInt()).isOne();
            assertThat(active.path("content").get(0).path("nickname").asText()).isEqualTo(sender.getNickname());
            String storedJson = redis.opsForList().range("chat:history:global", 0, -1).stream()
                    .filter(message -> json.readTree(message).path("chatId").asText().equals(target.chatId()))
                    .findFirst().orElseThrow();
            // The admin evidence endpoint must still work after the Redis list evicts this message.
            redis.opsForList().remove("chat:history:global", 1, storedJson);
            assertThat(history.findStoredMessage(target.chatId())).isEmpty();
            String sanctionPath = ADMIN + "/sanctions/" + sanctionId;
            assertThat(successful(request(http, "GET", sanctionPath + "/evidence", adminToken, null))
                    .path("content").asText()).isEqualTo(target.content());

            UserEntity moderator = member(true);
            var revoked = successful(request(http, "POST", sanctionPath + "/revoke", token(moderator, "ADMIN"), null));
            assertThat(revoked.path("revoked").asBoolean()).isTrue();
            assertThat(revoked.path("createdBy").asLong()).isEqualTo(admin.getId());
            assertThat(revoked.path("updatedBy").asLong()).isEqualTo(moderator.getId());
            assertThat(successful(request(http, "GET", listPath, adminToken, null)).path("totalElements").asInt()).isZero();
            assertThat(successful(request(http, "GET", listPath + "&activeOnly=false", adminToken, null))
                    .path("totalElements").asInt()).isOne();
            send.sendMessage(sender.getId(), chatRequest());
        }
    }

    @Test
    void 현재_관리자인_본인과_다른_관리자는_경고와_정지_대상이_될_수_없다() throws Exception {
        UserEntity admin = member(true);
        UserEntity promoted = member(false);
        ChatMessage ownMessage = publish(admin);
        ChatMessage beforePromotion = publish(promoted);
        ReflectionTestUtils.setField(promoted, "role", UserRole.ADMIN);
        users.saveAndFlush(promoted);
        ChatMessage beforeDemotion = publish(promoted);
        String adminToken = token(admin, "ADMIN");

        try (var http = HttpClient.newHttpClient()) {
            for (ChatMessage target : List.of(ownMessage, beforePromotion)) {
                for (String action : List.of("warnings", "bans")) {
                    String path = ADMIN + "/messages/" + target.chatId() + "/" + action;
                    var refused = request(http, "POST", path, adminToken, "{\"reason\":\"ABUSE\"}");
                    assertThat(refused.statusCode()).isEqualTo(403);
                    JsonNode error = json.readTree(refused.body()).path("error");
                    assertThat(error.path("code").asText()).isEqualTo("FORBIDDEN");
                    assertThat(error.path("message").asText()).contains("관리자에게는 채팅 경고 또는 정지를 적용할 수 없습니다");
                }
                assertThat(evidence.findByChatId(target.chatId())).isEmpty();
                assertThat(sanctions.findByEvidenceUserId(target.userId())).isEmpty();
            }

            ReflectionTestUtils.setField(promoted, "role", UserRole.USER);
            users.saveAndFlush(promoted);
            var warning = successful(request(http, "POST", ADMIN + "/messages/" + beforeDemotion.chatId() + "/warnings",
                    adminToken, "{\"reason\":\"ABUSE\"}"));
            assertThat(warning.path("sanctionType").asText()).isEqualTo("WARNING");
            assertThat(evidence.findByChatId(beforeDemotion.chatId())).hasValueSatisfying(chat ->
                    assertThat(chat.getUserId()).isEqualTo(promoted.getId()));
        }
    }

    @Test
    void 이전_공개_메시지는_읽을_수_있어도_제재_증거로_쓸_수_없다() throws Exception {
        UserEntity admin = member(true);
        UserEntity sender = member(false);
        String messageId = UUID.randomUUID().toString();
        String previousKey = "chat:original:" + messageId;
        LocalDateTime sentAt = LocalDateTime.now(SEOUL);
        var previousOriginal = new ChatMessage(messageId, sender.getId(), sender.getNickname(), sender.getRole(), "legacy", sentAt);
        redis.opsForValue().set(previousKey, json.writeValueAsString(previousOriginal), Duration.ofHours(24));
        String warningPath = ADMIN + "/messages/" + messageId + "/warnings";
        String adminToken = token(admin, "ADMIN");

        try (var http = HttpClient.newHttpClient()) {
            var missing = request(http, "POST", warningPath, adminToken, "{\"reason\":\"SPAM\"}");
            assertThat(missing.statusCode()).isEqualTo(404);
            redis.opsForList().rightPush("chat:history:global", """
                    {"chatId":"%s","nickname":"Legacy","content":"legacy","createdAt":"%s","messageType":"CHAT"}
                    """.formatted(messageId, sentAt));
            var visible = successful(request(http, "GET", "/api/v1/chats", null, null));
            assertThat(visible).anySatisfy(message -> {
                assertThat(message.path("chatId").asText()).isEqualTo(messageId);
                assertThat(message.has("userId")).isFalse();
                assertThat(message.has("messageType")).isFalse();
            });

            var unverified = request(http, "POST", warningPath, adminToken, "{\"reason\":\"SPAM\"}");
            assertThat(unverified.statusCode()).isEqualTo(409);
            assertThat(json.readTree(unverified.body()).path("error").path("message").asText())
                    .contains("작성자와 원본을 확인할 수 없어");
            assertThat(redis.hasKey(previousKey)).isTrue();
            assertThat(evidence.findByChatId(messageId)).isEmpty();
            assertThat(sanctions.findByEvidenceUserId(sender.getId())).isEmpty();
        }
    }

    @Test
    void 수동과_자동_경고를_합산하고_서울_자정_이후에도_BAN을_유지한다() throws Exception {
        UserEntity sender = member(false);
        UserEntity admin = member(true);
        ChatMessage target = publish(sender);
        try (var http = HttpClient.newHttpClient()) {
            var warning = successful(request(http, "POST", ADMIN + "/messages/" + target.chatId() + "/warnings",
                    token(admin, "ADMIN"), "{\"reason\":\"ADVERTISEMENT\"}"));
            assertThat(warning.path("expiresAt").asText()).startsWith("2026-12-04T23:59");
            assertDenied(sender, "CHAT_SANCTIONED", SanctionType.WARNING);
            assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(1);

            clock.advance(Duration.ofSeconds(30));
            for (int i = 0; i < 10; i++) {
                send.sendMessage(sender.getId(), chatRequest());
            }
            assertDenied(sender, "CHAT_RATE_LIMITED", SanctionType.WARNING);
            assertDenied(sender, "CHAT_SANCTIONED", SanctionType.WARNING);
            assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(2);

            clock.advance(Duration.ofSeconds(30));
            fillSlidingWindow(sender);
            assertDenied(sender, "CHAT_RATE_LIMITED", SanctionType.BAN);
            var records = sanctions.findByEvidenceUserId(sender.getId());
            assertThat(records).hasSize(4);
            var ban = records.getFirst();
            assertThat(ban.getCreatedBy()).isZero();
            assertThat(ban.getExpiresAt()).isNull();
            var blockedEvidence = evidence.findById(ban.getEvidenceId()).orElseThrow();
            assertThat(blockedEvidence.getContent()).isEqualTo("blocked evidence");
            assertThat(history.findStoredMessage(blockedEvidence.getChatId())).isEmpty();
            assertThat(history.findRecent(200)).noneMatch(message -> message.getChatId().equals(blockedEvidence.getChatId()));
            var active = successful(request(http, "GET", ADMIN + "/sanctions?userId=" + sender.getId(),
                    token(admin, "ADMIN"), null));
            assertThat(active.path("totalElements").asInt()).isOne();
            assertThat(active.path("content").get(0).path("sanctionType").asText()).isEqualTo("BAN");

            clock.set(LocalDateTime.of(2026, 12, 5, 0, 0));
            assertDenied(sender, "CHAT_SANCTIONED", SanctionType.BAN);
            successful(request(http, "POST", ADMIN + "/sanctions/" + ban.getId() + "/revoke",
                    token(admin, "ADMIN"), null));
            fillSlidingWindow(sender);
            assertDenied(sender, "CHAT_RATE_LIMITED", SanctionType.WARNING);
            assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(5);
        }
    }

    @Test
    void 종료된_제재와_참조가_끝난_증거만_종료_30일_후_삭제한다() {
        UserEntity sender = member(false);
        LocalDateTime now = LocalDateTime.now(clock);
        ChatEntity linked = evidence(sender, now.minusDays(41));
        ChatEntity orphan = evidence(sender, now.minusDays(41));
        ChatEntity recent = evidence(sender, now.minusDays(10));
        var keepBan = sanctions.saveAndFlush(ChatSanctionEntity.create(linked.getId(), SanctionType.BAN, SanctionReason.ABUSE, null));
        var removeWarning = sanctions.saveAndFlush(ChatSanctionEntity.create(
                linked.getId(), SanctionType.WARNING, SanctionReason.SPAM, now.minusDays(31)));
        var revoked = ChatSanctionEntity.create(orphan.getId(), SanctionType.BAN, SanctionReason.SPAM, null);
        revoked.revoke(now.minusDays(30));
        sanctions.saveAndFlush(revoked);
        var keepRecent = sanctions.saveAndFlush(ChatSanctionEntity.create(
                recent.getId(), SanctionType.WARNING, SanctionReason.SPAM, now.minusDays(29)));
        assertThat(sanctions.findRetentionCandidates(now.minusDays(30))).contains(sender.getId());

        moderation.purgeEnded(sender.getId(), now.minusDays(30));
        assertThat(sanctions.findById(keepBan.getId())).isPresent();
        assertThat(sanctions.findById(keepRecent.getId())).isPresent();
        assertThat(sanctions.findById(removeWarning.getId())).isEmpty();
        assertThat(sanctions.findById(revoked.getId())).isEmpty();
        assertThat(evidence.findById(linked.getId())).isPresent();
        assertThat(evidence.findById(orphan.getId())).isEmpty();
    }

    @Test
    void 실제_Redis_스크립트_오류는_경고와_증거를_생성하지_않는다() {
        UserEntity sender = member(false);
        redis.opsForValue().set("chat:rate-limit:" + sender.getId(), "wrong-type", Duration.ofSeconds(10));
        assertThatExceptionOfType(ChatRateLimitUnavailableException.class)
                .isThrownBy(() -> send.sendMessage(sender.getId(), chatRequest()));
        assertThat(sanctions.findByEvidenceUserId(sender.getId())).isEmpty();
    }

    @Test
    void 제재_저장_실패_시_먼저_insert한_증거도_롤백한다() {
        UserEntity sender = member(false);
        ChatMessage target = publish(sender);
        assertThatThrownBy(() -> moderation.recordManual(target, SanctionType.WARNING, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(evidence.findByChatId(target.chatId())).isEmpty();
        assertThat(sanctions.findByEvidenceUserId(sender.getId())).isEmpty();
        assertThat(history.findStoredMessage(target.chatId())).isPresent();
    }

    @Test
    void 욕설_경고는_날짜가_바뀌어도_누적하고_세_번_이상이어도_전송을_막지_않는다() {
        var sender = member(false);
        sendAbuseAndAwaitWarning(sender);
        var first = sanctions.findByEvidenceUserId(sender.getId());
        assertThat(first).singleElement().satisfies(s -> {
            assertThat(s.getSanctionType()).isEqualTo(SanctionType.WARNING);
            assertThat(s.getReason()).isEqualTo(SanctionReason.ABUSE);
            assertThat(s.getCreatedBy()).isZero();
        });
        send.sendMessage(sender.getId(), requestFor("일반 메시지"));
        clock.advance(Duration.ofDays(35));
        moderation.purgeEnded(sender.getId(), LocalDateTime.now(clock).minusDays(30));
        sendAbuseAndAwaitWarning(sender);
        sendAbuseAndAwaitWarning(sender);
        assertThat(sanctions.findActive(sender.getId(), LocalDateTime.now(clock)))
                .hasSize(3).allMatch(ChatSanctionEntity::isAbuseStrike);
        sendAbuseAndAwaitWarning(sender);
        send.sendMessage(sender.getId(), requestFor("전송 가능"));
        assertThat(sanctions.findByEvidenceUserId(sender.getId()))
                .hasSize(4).allMatch(ChatSanctionEntity::isAbuseStrike);
    }

    @Test
    void 관리자가_욕설로_직접_정지하면_해제할_때까지_전송을_막고_해제_후_경고를_다시_센다() {
        var sender = member(false);
        var target = publish(sender);
        moderation.recordManual(target, SanctionType.WARNING, SanctionReason.ABUSE);
        var ban = moderation.recordManual(target, SanctionType.BAN, SanctionReason.ABUSE);
        clock.advance(Duration.ofDays(31));
        assertDenied(sender, "CHAT_SANCTIONED", SanctionType.BAN);
        moderation.revoke(ban.getId());
        sendAbuseAndAwaitWarning(sender);
        assertThat(sanctions.findActive(sender.getId(), LocalDateTime.now(clock)))
                .hasSize(1).allMatch(ChatSanctionEntity::isAbuseStrike);
    }

    @Test
    void 도배_경고와_취소한_욕설_경고는_욕설_누적에서_제외한다() {
        var sender = member(false);
        moderation.recordManual(publish(sender), SanctionType.WARNING, SanctionReason.SPAM);
        clock.advance(Duration.ofSeconds(31));
        sendAbuseAndAwaitWarning(sender);
        var first = sanctions.findByEvidenceUserId(sender.getId()).getFirst();
        assertThat(first.getReason()).isEqualTo(SanctionReason.ABUSE);
        moderation.revoke(first.getId());
        sendAbuseAndAwaitWarning(sender);
        sendAbuseAndAwaitWarning(sender);
        send.sendMessage(sender.getId(), requestFor("아직 가능"));
        assertThat(sanctions.findActive(sender.getId(), LocalDateTime.now(clock)))
                .hasSize(2).allMatch(ChatSanctionEntity::isAbuseStrike);
    }

    @Test
    void 판별기가_정상으로_답한_단독_표현은_가리거나_경고하지_않는다() {
        var sender = member(false);
        send.sendMessage(sender.getId(), requestFor("ㅅㅂ"));
        String id = history.findRecent(1).getFirst().getChatId();
        // 단일 워커가 다음 메시지까지 처리한 뒤 첫 메시지의 결과를 확인한다.
        sendAbuseAndAwaitWarning(sender);
        assertThat(history.findRecent(2).getFirst().getContent()).isEqualTo("ㅅㅂ");
        assertThat(evidence.findByChatId(id)).isEmpty();
        assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(1);
    }

    @Test
    void 판별기가_찾은_욕설은_가리고_재전달돼도_경고는_한_번만_기록한다() {
        var sender = member(false);
        send.sendMessage(sender.getId(), requestFor("판별용 비하 표현"));
        var id = history.findRecent(1).getFirst().getChatId();
        var original = history.findStoredMessage(id).orElseThrow();
        await().atMost(Duration.ofSeconds(5)).until(() -> redis.hasKey("chat:masked:" + id));
        assertThat(history.findRecent(1).getFirst().getContent()).isEqualTo("****");
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(1));
        long before = worker.stats().judged();
        stream.add(original);
        send.sendMessage(sender.getId(), requestFor("판별용 광고"));
        send.sendMessage(sender.getId(), requestFor("판별용 개인정보"));
        await().atMost(Duration.ofSeconds(5)).until(() -> worker.stats().judged() >= before + 3);
        assertThat(history.findRecent(3)).allSatisfy(chat -> assertThat(chat.getContent()).isEqualTo("****"));
        assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(1);
        assertThat(evidence.findByChatId(id)).hasValueSatisfying(chat ->
                assertThat(chat.getContent()).isEqualTo("판별용 비하 표현"));
    }

    @Test
    void 기록에서_밀려난_욕설도_작성자를_찾아_경고한다() {
        var sender = member(false);
        var message = new ChatMessage(UUID.randomUUID().toString(), sender.getId(), sender.getNickname(),
                UserRole.USER, "판별용 비하 표현", LocalDateTime.now(clock));
        stream.add(message);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(1));
        assertThat(evidence.findByChatId(message.chatId())).hasValueSatisfying(chat -> {
            assertThat(chat.getNickname()).isEqualTo(sender.getNickname());
            assertThat(chat.getSentAt()).isEqualTo(message.createdAt());
        });
    }

    @Test
    void Redis_Stream이_유실된_뒤에도_다음_욕설을_판별한다() {
        var sender = member(false);
        redis.delete(ModerationStream.KEY);
        send.sendMessage(sender.getId(), requestFor("판별용 비하 표현"));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(sanctions.findByEvidenceUserId(sender.getId())).hasSize(1));
    }

    @Test
    void 여러_워커가_같은_욕설_세_건을_중복_처리해도_경고만_세_건_기록한다() throws Exception {
        var sender = member(false);
        var messages = List.of(publish(sender), publish(sender), publish(sender));
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(6)) {
            var jobs = IntStream.range(0, 6).mapToObj(i -> pool.submit(() -> {
                start.await();
                moderation.recordDetectedAbuse(messages.get(i % 3));
                return null;
            })).toList();
            start.countDown();
            for (var job : jobs) job.get(5, TimeUnit.SECONDS);
        }
        assertThat(sanctions.findByEvidenceUserId(sender.getId()))
                .hasSize(3).allMatch(ChatSanctionEntity::isAbuseStrike);
        send.sendMessage(sender.getId(), requestFor("전송 가능"));
    }

    private void sendAbuseAndAwaitWarning(UserEntity sender) {
        send.sendMessage(sender.getId(), requestFor("판별용 비하 표현"));
        String id = history.findRecent(1).getFirst().getChatId();
        await().atMost(Duration.ofSeconds(5)).until(() -> evidence.findByChatId(id).isPresent());
    }

    private ChatMessageRequest requestFor(String content) {
        var request = new ChatMessageRequest();
        ReflectionTestUtils.setField(request, "content", content);
        return request;
    }

    private void fillSlidingWindow(UserEntity sender) {
        String key = "chat:rate-limit:" + sender.getId();
        // Isolate the sanction clock from Redis TIME. The real sliding-window boundary has its own integration tests.
        redis.delete(key);
        for (int i = 0; i < 10; i++) {
            send.sendMessage(sender.getId(), chatRequest());
        }
    }

    private void assertDenied(UserEntity sender, String code, SanctionType type) {
        assertThatExceptionOfType(ChatRateLimitedException.class)
                .isThrownBy(() -> send.sendMessage(sender.getId(), chatRequest()))
                .satisfies(error -> {
                    assertThat(error.getCode()).isEqualTo(code);
                    assertThat(error.getSanctionType()).isEqualTo(type);
                });
    }

    private ChatEntity evidence(UserEntity sender, LocalDateTime timestamp) {
        return evidence.saveAndFlush(ChatEntity.create(UUID.randomUUID().toString(), sender.getId(),
                "evidence", sender.getNickname(), timestamp));
    }

    private ChatMessage publish(UserEntity sender) {
        var result = new ChatMessage(UUID.randomUUID().toString(), sender.getId(), sender.getNickname(), sender.getRole(),
                "manual evidence", LocalDateTime.now(clock));
        history.saveAndPublish(result);
        return result;
    }

    private UserEntity member(boolean admin) {
        int id = IDS.incrementAndGet();
        String email = "moderation" + id + "@example.test";
        String phone = "010" + "%08d".formatted(id);
        return users.saveAndFlush(admin ? UserEntity.createAdmin(email, "fixture", "Admin", "Mod" + id, phone)
                : UserEntity.create(email, "fixture", "User", "User" + id, phone));
    }

    private String token(UserEntity user, String claim) {
        return jwt.createAccessToken(user.getEmail(), user.getName(), user.getNickname(), claim);
    }

    private ChatMessageRequest chatRequest() {
        return requestFor("blocked evidence");
    }

    private HttpResponse<String> request(HttpClient client, String method, String path, String token, String payload) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (payload != null) {
            request.header("Content-Type", "application/json");
        }
        return client.send(request.method(method, payload == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode successful(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    static class TestClock extends Clock {
        private volatile Instant time = Instant.EPOCH;

        @Override
        public ZoneId getZone() { return SEOUL; }

        @Override
        public Clock withZone(ZoneId zone) { return Clock.fixed(time, zone); }

        @Override
        public Instant instant() { return time; }

        void set(LocalDateTime value) { time = value.atZone(SEOUL).toInstant(); }

        void advance(Duration duration) { time = time.plus(duration); }
    }

    @TestConfiguration
    static class TimeConfig {
        @Bean @Primary
        TestClock mutableClock() {
            return new TestClock();
        }
    }
}
