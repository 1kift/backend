package io.github.kift.server.api.order.concurrency.support;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * 요청 N개를 "동시에 출발"시키는 헬퍼.
 * 모든 작업이 ready 래치에서 대기하다가 start 래치가 열리는 순간 한꺼번에 실행된다 (18:00:00 정각 상황).
 */
public final class  ConcurrencyRunner {

    private static final int POOL_SIZE = 32;

    private ConcurrencyRunner() {}

    /**
     * @param requestCount 요청 수
     * @param task         요청 번호(0부터)를 받아 실행할 작업. 예외를 던지면 실패로 집계한다.
     */
    public static Result run(int requestCount, IntConsumer task) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(POOL_SIZE);
        CountDownLatch ready = new CountDownLatch(Math.min(requestCount, POOL_SIZE));
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(requestCount);

        AtomicInteger success = new AtomicInteger();
        Map<String, AtomicInteger> failures = new ConcurrentHashMap<>();

        long begin = System.nanoTime();
        for (int i = 0; i < requestCount; i++) {
            int index = i;
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    task.accept(index);
                    success.incrementAndGet();
                } catch (Throwable e) {
                    failures.computeIfAbsent(describe(e), k -> new AtomicInteger()).incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await();        // 풀의 스레드가 모두 대기 상태에 들어올 때까지
        start.countDown();    // 동시에 출발
        boolean finished = done.await(60, TimeUnit.SECONDS);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        executor.shutdownNow();

        if (!finished) {
            throw new IllegalStateException("동시성 테스트가 60초 안에 끝나지 않았습니다.");
        }

        Map<String, Integer> failureCounts = new ConcurrentHashMap<>();
        failures.forEach((k, v) -> failureCounts.put(k, v.get()));
        return new Result(requestCount, success.get(), Map.copyOf(failureCounts), elapsedMs);
    }

    private static String describe(Throwable e) {
        if (e instanceof io.github.kift.common.web.exception.BusinessException be) {
            return be.getErrorCode().code();
        }
        return e.getClass().getSimpleName();
    }

    public record Result(int requests, int success, Map<String, Integer> failures, long elapsedMs) {

        public int failureCount() {
            return failures.values().stream().mapToInt(Integer::intValue).sum();
        }

        @Override
        public String toString() {
            return "요청=%d, 성공=%d, 실패=%d %s, 소요=%dms"
                    .formatted(requests, success, failureCount(), failures, elapsedMs);
        }
    }
}
