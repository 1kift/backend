package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.moderation.ModerationDataset.Row;
import io.github.kift.server.chat.moderation.ai.BatchLlmMessageClassifier;
import io.github.kift.server.chat.moderation.ai.Label;
import io.github.kift.server.chat.moderation.redis.ModerationStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

import static io.github.kift.server.chat.moderation.ModerationDataset.loadChats;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 채팅 5000개를 실제 흐름(기록·방송 → Redis Stream → 워커 → Claude → 가리기)으로 보낸다 (docs/chat/04-connect.md).
 * 일반 채팅 사이에 문제 채팅이 섞여 있다. 정답은 채팅 파일과 따로 둔 정답 파일에서 줄 번호로 맞춘다. 문제 채팅만 *****로 바뀌는지, 일반 채팅이 느려지지 않는지 본다.
 * 진짜 Claude(GMS)와 시험용 Redis가 필요하다. 시험용 Redis는 6379가 아닌 포트로 따로 띄운다(DB를 비운다).
 */
@EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "GMS_BASE_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "EVAL_REDIS_PORT", matches = "(?!6379$)\\d+")
class ChatModerationFlowTest {

    private static final ClassPathResource CHATS = new ClassPathResource("moderation/chat-5000.txt");             // 한 줄에 채팅 하나
    private static final ClassPathResource ANSWERS = new ClassPathResource("moderation/chat-5000-answers.csv");  // no, expected
    private static final int SEND_PER_SECOND = 100;        // 붐비는 채팅
    private static final int BATCH_SIZE = 50;              // application.yaml과 같다
    private static final int WORKERS = 4;                  // application.yaml과 같다 (서버 1대)
    private static final Set<Integer> FAIL_CALLS = Set.of(10, 11);   // 이 순번의 판별 요청은 일부러 실패시킨다
    private static final Duration WAIT_LIMIT = Duration.ofMinutes(10);
    private static final double MAX_FALSE_POSITIVE = 5.0;
    private static final double MIN_DETECTION = 80.0;
    private static final double MAX_GAVE_UP = 1.0;

    @Test
    void 채팅_5000개_사이의_문제_채팅만_가린다() throws Exception {
        List<Row> rows = loadChats(CHATS, ANSWERS);
        assertThat(rows).hasSize(5000);

        var factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", Integer.parseInt(System.getenv("EVAL_REDIS_PORT"))));
        factory.afterPropertiesSet();
        factory.start();
        var redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
        redis.execute(connection -> {
            connection.serverCommands().flushDb();   // 시험용 Redis만 쓴다 (6379는 막아 둠)
            return null;
        }, true);

        JsonMapper json = JsonMapper.builder().build();
        ChannelTopic topic = new ChannelTopic("chat:broadcast");
        var history = new ChatHistoryRepository(redis, json, 200, topic);
        var stream = new ModerationStream(redis, true);

        // 화면 쪽: 방송을 받아 일반 채팅 수와 가림 알림 시각을 센다
        LongAdder delivered = new LongAdder();
        Map<String, Long> maskedAt = new ConcurrentHashMap<>();
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        container.setTaskExecutor(new SyncTaskExecutor());
        container.addMessageListener((message, pattern) -> {
            try {
                JsonNode node = json.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
                if (ChatVisibilityEvent.CHAT_MASKED.equals(node.path("eventType").asText())) {
                    maskedAt.putIfAbsent(node.path("chatId").asText(), System.nanoTime());
                } else if (node.hasNonNull("content")) {
                    delivered.increment();
                }
            } catch (JacksonException ignored) {
                // 구독 확인용 빈 메시지
            }
        }, topic);
        container.afterPropertiesSet();
        container.start();
        waitForSubscriber(redis, topic);

        // 판별: 실제 설정의 Claude. 정해 둔 순번의 요청은 일부러 실패시켜 "남겨 두었다 다시 판별"을 본다.
        MessageClassifier claude = new BatchLlmMessageClassifier(BatchLlmMessageClassifier.claude(
                System.getenv("GMS_BASE_URL"), System.getenv("GMS_KEY"), "claude-haiku-5-5"));
        AtomicInteger calls = new AtomicInteger();
        List<Integer> failedSizes = new CopyOnWriteArrayList<>();
        MessageClassifier classifier = new MessageClassifier() {
            @Override
            public Optional<SanctionReason> classify(String message) {
                return claude.classify(message);
            }

            @Override
            public Map<Integer, Optional<SanctionReason>> classifyAll(List<String> messages) {
                if (FAIL_CALLS.contains(calls.incrementAndGet())) {
                    failedSizes.add(messages.size());
                    throw new IllegalStateException("시험: 일부러 실패");
                }
                return claude.classifyAll(messages);
            }
        };
        var worker = new ChatModerationWorker(stream, classifier, history, BATCH_SIZE, WORKERS);

        Map<String, Row> sent = new LinkedHashMap<>();
        Map<String, Long> sentAt = new ConcurrentHashMap<>();
        List<Long> publishMicros = new ArrayList<>();
        List<Long> enqueueMicros = new ArrayList<>();
        try {
            worker.start();

            // 초당 SEND_PER_SECOND개씩 보낸다. ChatService.sendMessage()가 하는 두 줄과 같다.
            long start = System.nanoTime();
            for (int i = 0; i < rows.size(); i++) {
                sleepUntil(start + i * 1_000_000_000L / SEND_PER_SECOND);
                Row row = rows.get(i);
                long userId = i % 300 + 1;
                var message = new ChatMessage(java.util.UUID.randomUUID().toString(), userId, "user" + userId,
                        UserRole.USER, row.content(), LocalDateTime.now());
                long t0 = System.nanoTime();
                history.saveAndPublish(message);
                long t1 = System.nanoTime();
                stream.add(message);
                long t2 = System.nanoTime();
                publishMicros.add((t1 - t0) / 1_000);
                enqueueMicros.add((t2 - t1) / 1_000);
                sentAt.put(message.chatId(), t0);
                sent.put(message.chatId(), row);
            }
            long sentSeconds = (System.nanoTime() - start) / 1_000_000_000L;

            // 모두 판별(또는 포기)될 때까지 기다린다
            long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
            long nextReport = 0;
            while (true) {
                var stats = worker.stats();
                long pending = pendingCount(redis);
                if (stats.judged() + stats.gaveUp() >= rows.size() && pending == 0) {
                    break;
                }
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("판별이 " + WAIT_LIMIT + " 안에 끝나지 않았다: " + stats + ", 남은 채팅 " + pending);
                }
                if (System.nanoTime() >= nextReport) {
                    System.out.printf("    진행: %ds, 판별 %d / 가림 %d / 실패 묶음 %d / 포기 %d / ACK 대기 %d%n",
                            (System.nanoTime() - start) / 1_000_000_000L, stats.judged(), stats.masked(),
                            stats.failedBatches(), stats.gaveUp(), pending);
                    nextReport = System.nanoTime() + 10_000_000_000L;
                }
                Thread.sleep(500);
            }
            long doneSeconds = (System.nanoTime() - start) / 1_000_000_000L;
            Thread.sleep(1_000);   // 마지막 방송이 구독 쪽에 닿을 시간

            report(rows.size(), sent, sentAt, maskedAt, redis, history, worker.stats(), delivered.sum(),
                    publishMicros, enqueueMicros, failedSizes, sentSeconds, doneSeconds, calls.get());
        } finally {
            worker.stop();
            container.stop();
            container.destroy();
            factory.destroy();
        }
    }

    private void report(int total, Map<String, Row> sent, Map<String, Long> sentAt, Map<String, Long> maskedAt,
                        StringRedisTemplate redis, ChatHistoryRepository history, ChatModerationWorker.Stats stats,
                        long delivered, List<Long> publishMicros, List<Long> enqueueMicros, List<Integer> failedSizes,
                        long sentSeconds, long doneSeconds, int calls) {
        // 저장된 가림 표시(chat:masked:{chatId})로 센다
        List<String> ids = new ArrayList<>(sent.keySet());
        List<String> marks = redis.opsForValue().multiGet(ids.stream().map(id -> "chat:masked:" + id).toList());
        Set<String> masked = new HashSet<>();
        for (int i = 0; i < ids.size(); i++) {
            if (marks.get(i) != null) {
                masked.add(ids.get(i));
            }
        }

        long problems = sent.values().stream().filter(Row::isProblem).count();
        long caught = sent.entrySet().stream().filter(e -> e.getValue().isProblem() && masked.contains(e.getKey())).count();
        long normals = total - problems;
        long wrong = sent.entrySet().stream().filter(e -> !e.getValue().isProblem() && masked.contains(e.getKey())).count();
        double falsePositive = percent(wrong, normals);
        double detection = percent(caught, problems);

        // 최근 기록(200개)을 읽으면 가린 채팅만 *****로 보여야 한다
        List<ChatMessageResponse> recent = history.findRecent(200);
        long recentMasked = recent.stream().filter(r -> ChatMessage.MASKED_CONTENT.equals(r.getContent())).count();
        long recentMismatch = recent.stream()
                .filter(r -> masked.contains(r.getChatId()) != ChatMessage.MASKED_CONTENT.equals(r.getContent()))
                .count();

        List<Long> maskSeconds = masked.stream().filter(maskedAt::containsKey)
                .map(id -> (maskedAt.get(id) - sentAt.get(id)) / 1_000_000).sorted().toList();
        List<Long> publish = publishMicros.stream().sorted().toList();
        List<Long> enqueue = enqueueMicros.stream().sorted().toList();
        int retried = failedSizes.stream().mapToInt(Integer::intValue).sum();

        System.out.println("    === 채팅 5000개 흐름 (초당 " + SEND_PER_SECOND + "개, 워커 " + WORKERS + "개, 묶음 최대 " + BATCH_SIZE + "개) ===");
        System.out.printf("    보내기       %d초 동안 %d개. 모두 판별까지 %d초%n", sentSeconds, total, doneSeconds);
        System.out.printf("    방송         %d / %d개가 구독 쪽에 닿음%n", delivered, total);
        System.out.printf("    일반 채팅 시간  기록·방송 p50 %.1fms / p95 %.1fms, Stream 넣기 p50 %.1fms / p95 %.1fms%n",
                percentile(publish, 50) / 1000.0, percentile(publish, 95) / 1000.0,
                percentile(enqueue, 50) / 1000.0, percentile(enqueue, 95) / 1000.0);
        System.out.printf("    탐지율       %d/%d (%.1f%%)%n", caught, problems, detection);
        for (Label type : List.of(Label.ABUSE, Label.ADVERTISEMENT, Label.PRIVACY)) {
            long all = sent.values().stream().filter(r -> r.expected() == type).count();
            long hit = sent.entrySet().stream().filter(e -> e.getValue().expected() == type && masked.contains(e.getKey())).count();
            System.out.printf("      %-14s %d/%d%n", type, hit, all);
        }
        System.out.printf("    오탐률       %d/%d (%.1f%%)%n", wrong, normals, falsePositive);
        System.out.printf("    가림 알림     %d개 받음 (가림 표시 %d개)%n", maskedAt.size(), masked.size());
        if (!maskSeconds.isEmpty()) {
            System.out.printf("    보내고 가려지기까지  p50 %.1f초 / p95 %.1f초 / 최대 %.1f초%n",
                    percentile(maskSeconds, 50) / 1000.0, percentile(maskSeconds, 95) / 1000.0,
                    maskSeconds.getLast() / 1000.0);
        }
        System.out.printf("    최근 기록 200개  ***** %d개, 가림 표시와 어긋남 %d개%n", recentMasked, recentMismatch);
        System.out.printf("    판별 요청     %d번 (일부러 실패 %d번, 그 안의 채팅 %d개는 남겨 두었다가 다시 판별)%n",
                calls, failedSizes.size(), retried);
        System.out.printf("    워커         %s%n", stats);

        System.out.println("    -- 놓친 문제 채팅 --");
        sent.entrySet().stream().filter(e -> e.getValue().isProblem() && !masked.contains(e.getKey()))
                .forEach(e -> System.out.printf("      [%s] %s%n", e.getValue().expected(), e.getValue().content()));
        System.out.println("    -- 잘못 가린 일반 채팅 --");
        sent.entrySet().stream().filter(e -> !e.getValue().isProblem() && masked.contains(e.getKey()))
                .forEach(e -> System.out.printf("      %s%n", e.getValue().content()));

        assertThat(delivered).as("일반 채팅 방송").isEqualTo(total);
        assertThat(stats.judged() + stats.gaveUp()).as("판별 또는 포기한 채팅").isEqualTo(total);
        assertThat(percent(stats.gaveUp(), total)).as("포기 비율").isLessThanOrEqualTo(MAX_GAVE_UP);
        assertThat(failedSizes).as("일부러 실패시킨 묶음").hasSize(FAIL_CALLS.size());
        assertThat(falsePositive).as("오탐률").isLessThanOrEqualTo(MAX_FALSE_POSITIVE);
        assertThat(detection).as("탐지율").isGreaterThanOrEqualTo(MIN_DETECTION);
        assertThat(maskedAt.keySet()).as("가림 알림").isEqualTo(masked);
        assertThat(recentMismatch).as("최근 기록의 ***** 표시").isZero();
    }

    private static void waitForSubscriber(StringRedisTemplate redis, ChannelTopic topic) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            Long receivers = redis.convertAndSend(topic.getTopic(), "{}");
            if (receivers != null && receivers > 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("구독이 붙지 않았다");
    }

    private static long pendingCount(StringRedisTemplate redis) {
        return redis.opsForStream().pending(ModerationStream.KEY, ModerationStream.GROUP).getTotalPendingMessages();
    }

    private static void sleepUntil(long nanos) throws InterruptedException {
        long wait = nanos - System.nanoTime();
        if (wait > 0) {
            Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
        }
    }

    private static double percent(long part, long total) {
        return total == 0 ? 0 : part * 100.0 / total;
    }

    private static long percentile(List<Long> sorted, int p) {
        int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(index, 0));
    }

}
