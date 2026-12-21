package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.moderation.redis.ModerationStream;
import io.github.kift.server.chat.moderation.redis.ModerationStream.Entry;
import io.github.kift.server.chat.moderation.redis.ModerationStream.Pending;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/**
 * Redis Stream에서 채팅을 묶어 꺼내 판별하고, 문제 채팅을 가린다 (docs/chat/04-connect.md ③④).
 * 판별에 실패한 채팅은 ACK하지 않고 남겨 두었다가 다시 판별한다.
 * 욕설은 경고를 기록한다. 광고와 개인정보는 가리기만 한다.
 */
@Slf4j
public class ChatModerationWorker implements SmartLifecycle {

    static final Duration RETRY_AFTER = Duration.ofSeconds(60);   // 묶음 1번의 시간 제한(30초)보다 길게
    static final int MAX_DELIVERIES = 3;                            // 처음 1번 + 다시 2번
    private static final Duration RETRY_CHECK_INTERVAL = Duration.ofSeconds(10);
    private static final Duration IDLE_SLEEP = Duration.ofMillis(200);
    private static final Duration ERROR_SLEEP = Duration.ofSeconds(1);

    private final ModerationStream stream;
    private final MessageClassifier classifier;
    private final ChatHistoryRepository history;
    private final Consumer<ChatMessage> warnAbuse;
    private final int batchSize;
    private final int workers;
    private final String serverId = UUID.randomUUID().toString().substring(0, 8);
    private final List<Thread> threads = new ArrayList<>();
    private final LongAdder judged = new LongAdder();
    private final LongAdder masked = new LongAdder();
    private final LongAdder failedBatches = new LongAdder();
    private final LongAdder gaveUp = new LongAdder();
    private volatile boolean running;

    public ChatModerationWorker(ModerationStream stream, MessageClassifier classifier, ChatHistoryRepository history,
                                Consumer<ChatMessage> warnAbuse, int batchSize, int workers) {
        this.stream = stream;
        this.classifier = classifier;
        this.history = history;
        this.warnAbuse = warnAbuse;
        this.batchSize = batchSize;
        this.workers = workers;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        stream.createGroup();
        running = true;
        for (int i = 0; i < workers; i++) {
            String consumer = serverId + "-" + i;   // 스레드 하나가 소비자 하나다
            threads.add(Thread.ofPlatform().name("chat-moderation-" + i).start(() -> run(consumer)));
        }
    }

    // 판별 중이던 묶음은 ACK되지 않았으니, 60초 뒤 다른 서버의 워커가 이어받는다.
    @Override
    public synchronized void stop() {
        running = false;
        threads.forEach(Thread::interrupt);
        for (Thread thread : threads) {
            try {
                thread.join(Duration.ofSeconds(5));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        threads.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public Stats stats() {
        return new Stats(judged.sum(), masked.sum(), failedBatches.sum(), gaveUp.sum());
    }

    private void run(String consumer) {
        long nextRetryCheck = System.nanoTime();
        while (running) {
            try {
                if (System.nanoTime() >= nextRetryCheck) {
                    retryIdle(consumer);
                    nextRetryCheck = System.nanoTime() + RETRY_CHECK_INTERVAL.toNanos();
                }
                List<Entry> entries = stream.readNew(consumer, batchSize);
                if (entries.isEmpty()) {
                    Thread.sleep(IDLE_SLEEP);   // 한산하면 잠깐 쉰다
                } else {
                    judge(entries);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                // Redis가 잠깐 끊긴 경우 등. 꺼낸 채팅은 ACK되지 않았으니 남아 있다.
                log.warn("채팅 판별 워커 오류: {}", e.getClass().getSimpleName());
                try {
                    Thread.sleep(ERROR_SLEEP);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** 한 묶음을 판별한다. 문제 채팅은 가리고, 답이 있는 채팅만 ACK한다. */
    void judge(List<Entry> entries) {
        Map<Integer, Optional<SanctionReason>> verdicts;
        try {
            verdicts = classifier.classifyAll(entries.stream().map(Entry::content).toList());
        } catch (RuntimeException e) {
            failedBatches.increment();
            log.warn("채팅 {}개 판별 실패. ACK하지 않고 남겨 두어 나중에 다시 판별한다: {}",
                    entries.size(), e.getClass().getSimpleName());
            return;
        }

        List<String> done = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Optional<SanctionReason> verdict = verdicts.get(i);
            if (verdict == null) {
                continue;   // 답에서 빠진 채팅은 남겨 둔다
            }
            Entry entry = entries.get(i);
            if (verdict.isPresent()) {
                var message = entry.message();
                try {
                    history.maskAndPublish(ChatVisibilityEvent.masked(message.chatId()));
                    if (verdict.get() == SanctionReason.ABUSE) {
                        // 이전 버전의 항목만 최근 기록에서 복구한다. 작성자를 추측해서 제재하지 않는다.
                        if (message.userId() == null) {
                            history.findStoredMessage(message.chatId())
                                    .filter(stored -> stored.userId() != null && message.content().equals(stored.content()))
                                    .ifPresent(warnAbuse);
                        } else {
                            warnAbuse.accept(message);
                        }
                    }
                    masked.increment();
                } catch (RuntimeException e) {
                    log.warn("채팅 가림 또는 경고 처리 실패: chatId={}, error={}", message.chatId(), e.getClass().getSimpleName());
                    continue; // 실패한 항목만 남기고 같은 묶음의 나머지는 처리한다.
                }
            }
            done.add(entry.id());
        }
        stream.ack(done);
        judged.add(done.size());
    }

    /** 오래 ACK되지 않은 채팅을 가져와 다시 판별한다. 여러 번 실패한 채팅은 포기한다. */
    void retryIdle(String consumer) {
        List<Pending> idle = stream.findIdle(RETRY_AFTER, batchSize);
        if (idle.isEmpty()) {
            return;
        }
        List<String> giveUp = idle.stream().filter(p -> p.deliveries() >= MAX_DELIVERIES).map(Pending::id).toList();
        if (!giveUp.isEmpty()) {
            stream.ack(giveUp);
            gaveUp.add(giveUp.size());
            log.warn("채팅 {}개는 {}번 판별하지 못해 포기한다: {}", giveUp.size(), MAX_DELIVERIES, giveUp);
        }
        List<String> retry = idle.stream().filter(p -> p.deliveries() < MAX_DELIVERIES).map(Pending::id).toList();
        List<Entry> claimed = stream.claim(consumer, RETRY_AFTER, retry);
        if (!claimed.isEmpty()) {
            judge(claimed);
        }
    }

    /** judged: 판별을 마치고 ACK한 채팅 수. gaveUp: 포기하고 ACK한 채팅 수. */
    public record Stats(long judged, long masked, long failedBatches, long gaveUp) {
    }
}
