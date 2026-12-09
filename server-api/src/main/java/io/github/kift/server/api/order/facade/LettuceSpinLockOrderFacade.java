package io.github.kift.server.api.order.facade;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 3단계 ①: Lettuce 스핀 락. Redis의 SET NX PX로 락을 잡고, 못 잡으면 잠깐 쉬고 다시 시도한다.
 *
 * <ul>
 *   <li>획득: SET order:lock:{eventId} {token} NX PX {lease}. 키가 없을 때만 저장된다.</li>
 *   <li>TTL(lease): 락을 잡은 서버가 죽어도 락이 영원히 남지 않게 한다.</li>
 *   <li>해제: 토큰이 내 것일 때만 지운다. GET 후 DEL은 그 사이에 TTL이 끝나고 남의 락이 생길 수 있어서 Lua로 한 번에 한다.</li>
 * </ul>
 *
 * <p>락이 Redis에 있으므로 서버가 여러 대여도 같은 락을 본다.
 * 한계: 기다리는 요청이 계속 SET을 보내서(스핀) Redis에 부하를 준다.
 * 트랜잭션이 TTL보다 오래 걸리면 락이 먼저 풀려서 다른 요청이 들어온다.
 */
@Component
@ConditionalOnProperty(name = "kift.order.redis-lock.enabled", havingValue = "true")
public class LettuceSpinLockOrderFacade implements OrderCreator {

    static final String KEY_PREFIX = "order:lock:";

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            end
            return 0
            """, Long.class);

    private final OrderService orderService;
    private final StringRedisTemplate redisTemplate;
    private final Duration waitTimeout;
    private final Duration leaseTime;
    private final Duration spinInterval;

    /** 관찰용: SET NX 시도 횟수. 테스트 로그와 문서 수치에 쓴다. */
    private final AtomicLong attemptCount = new AtomicLong();

    public LettuceSpinLockOrderFacade(
            OrderService orderService,
            StringRedisTemplate redisTemplate,
            @Value("${kift.order.lock-wait-timeout:5s}") Duration waitTimeout,
            @Value("${kift.order.lock-lease-time:5s}") Duration leaseTime,
            @Value("${kift.order.lock-spin-interval:20ms}") Duration spinInterval
    ) {
        this.orderService = orderService;
        this.redisTemplate = redisTemplate;
        this.waitTimeout = waitTimeout;
        this.leaseTime = leaseTime;
        this.spinInterval = spinInterval;
    }

    @Override
    public OrderCreateResponse create(Long userId, String eventId) {
        String key = KEY_PREFIX + eventId;
        String token = UUID.randomUUID().toString();

        acquire(key, token);
        try {
            return orderService.create(userId, eventId);   // 트랜잭션이 커밋된 뒤에
        } finally {
            release(key, token);                            // 락을 푼다
        }
    }

    public long attemptCount() {
        return attemptCount.get();
    }

    public void resetAttemptCount() {
        attemptCount.set(0);
    }

    private void acquire(String key, String token) {
        long deadline = System.nanoTime() + waitTimeout.toNanos();
        while (true) {
            attemptCount.incrementAndGet();
            if (Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, token, leaseTime))) {
                return;
            }
            if (System.nanoTime() >= deadline) {
                throw new BusinessException(OrderErrorCode.ORDER_LOCK_TIMEOUT);
            }
            try {
                Thread.sleep(spinInterval.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BusinessException(OrderErrorCode.ORDER_LOCK_TIMEOUT);
            }
        }
    }

    private void release(String key, String token) {
        redisTemplate.execute(UNLOCK_SCRIPT, List.of(key), token);
    }
}
