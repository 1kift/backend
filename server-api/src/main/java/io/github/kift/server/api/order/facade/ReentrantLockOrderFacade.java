package io.github.kift.server.api.order.facade;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 1단계 개선: 이벤트별 ReentrantLock으로 주문 생성 트랜잭션 전체를 감싼다.
 *
 * <ul>
 *   <li>이벤트마다 락이 따로라서 서로 다른 이벤트의 주문은 서로 기다리지 않는다.</li>
 *   <li>tryLock 대기 시간을 넘기면 무한정 기다리지 않고 ORDER_LOCK_TIMEOUT으로 실패한다.</li>
 * </ul>
 *
 * <p>한계: 락은 이 JVM 안에만 있다. 서버가 2대 이상이면 서로의 락을 모른다.
 * 또 락 맵은 이벤트 수만큼 커지고 지워지지 않는다 (안전하게 지우려면 참조 카운트 등이 필요하다).
 */
@Component
public class ReentrantLockOrderFacade implements OrderCreator {

    private final OrderService orderService;
    private final Duration waitTimeout;
    private final ConcurrentMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    public ReentrantLockOrderFacade(
            OrderService orderService,
            @Value("${kift.order.lock-wait-timeout:5s}") Duration waitTimeout
    ) {
        this.orderService = orderService;
        this.waitTimeout = waitTimeout;
    }

    @Override
    public OrderCreateResponse create(Long userId, String eventId) {
        ReentrantLock lock = locks.computeIfAbsent(eventId, k -> new ReentrantLock());

        acquire(lock);
        try {
            return orderService.create(userId, eventId);   // 트랜잭션이 커밋된 뒤에
        } finally {
            lock.unlock();                                  // 락을 푼다
        }
    }

    private void acquire(ReentrantLock lock) {
        try {
            if (!lock.tryLock(waitTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new BusinessException(OrderErrorCode.ORDER_LOCK_TIMEOUT);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(OrderErrorCode.ORDER_LOCK_TIMEOUT);
        }
    }
}
