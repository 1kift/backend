package io.github.kift.server.api.order.facade;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 3단계 ②: Redisson RLock.
 *
 * <ul>
 *   <li>대기: 스핀하지 않는다. 락이 풀리면 Redis pub/sub 알림을 받고 다시 시도한다.</li>
 *   <li>만료: leaseTime을 주지 않으면 watchdog이 락을 잡고 있는 동안 TTL을 자동으로 연장한다.
 *       트랜잭션이 길어져도 락이 먼저 풀리지 않고, 서버가 죽으면 연장이 멈춰 결국 풀린다.</li>
 *   <li>해제: 락을 잡은 스레드만 풀 수 있다 (Redisson이 클라이언트 ID + 스레드 ID로 확인한다).</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "kift.order.redis-lock.enabled", havingValue = "true")
public class RedissonLockOrderFacade implements OrderCreator {

    static final String KEY_PREFIX = "order:lock:";

    private final OrderService orderService;
    private final RedissonClient redissonClient;
    private final Duration waitTimeout;

    public RedissonLockOrderFacade(
            OrderService orderService,
            RedissonClient redissonClient,
            @Value("${kift.order.lock-wait-timeout:5s}") Duration waitTimeout
    ) {
        this.orderService = orderService;
        this.redissonClient = redissonClient;
        this.waitTimeout = waitTimeout;
    }

    @Override
    public OrderCreateResponse create(Long userId, String eventId) {
        RLock lock = redissonClient.getLock(KEY_PREFIX + eventId);

        acquire(lock);
        try {
            return orderService.create(userId, eventId);   // 트랜잭션이 커밋된 뒤에
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();                              // 락을 푼다
            }
        }
    }

    private void acquire(RLock lock) {
        try {
            // leaseTime 없이 호출 → watchdog 사용
            if (!lock.tryLock(waitTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new BusinessException(OrderErrorCode.ORDER_LOCK_TIMEOUT);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(OrderErrorCode.ORDER_LOCK_TIMEOUT);
        }
    }
}
