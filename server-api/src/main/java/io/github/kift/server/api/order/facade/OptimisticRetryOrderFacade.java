package io.github.kift.server.api.order.facade;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;
import io.github.kift.server.api.order.stock.StockVersionConflictException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 2단계 ②: 낙관적 락 재시도. 버전 충돌로 롤백된 주문 생성을 새 트랜잭션으로 다시 시도한다.
 *
 * <p>재시도는 트랜잭션 바깥에서 해야 한다. 같은 트랜잭션 안에서 다시 읽으면 REPEATABLE READ 스냅샷 때문에
 * 충돌 전의 옛 재고가 그대로 보여서 계속 충돌한다. 그래서 @Transactional을 붙이지 않는다.
 *
 * <ul>
 *   <li>최대 시도 횟수(kift.order.optimistic-max-attempts)를 넘기면 ORDER_RETRY_EXHAUSTED로 실패한다.</li>
 *   <li>충돌하면 잠깐(kift.order.optimistic-retry-backoff) 쉬고 다시 시도한다.</li>
 *   <li>재고 소진(OUT_OF_STOCK) 등 BusinessException은 재시도하지 않고 그대로 던진다.</li>
 * </ul>
 *
 * <p>한계: 선착순처럼 같은 row에 충돌이 몰리면 한 번에 한 요청만 성공하고 나머지는 모두 재시도한다.
 */
@Component
public class OptimisticRetryOrderFacade implements OrderCreator {

    private final OrderService orderService;
    private final int maxAttempts;
    private final Duration backoff;

    /** 관찰용: 지금까지의 재시도 횟수 (충돌 횟수). 테스트 로그와 문서 수치에 쓴다. */
    private final AtomicLong retryCount = new AtomicLong();

    public OptimisticRetryOrderFacade(
            OrderService orderService,
            @Value("${kift.order.optimistic-max-attempts:50}") int maxAttempts,
            @Value("${kift.order.optimistic-retry-backoff:10ms}") Duration backoff
    ) {
        this.orderService = orderService;
        this.maxAttempts = maxAttempts;
        this.backoff = backoff;
    }

    @Override
    public OrderCreateResponse create(Long userId, String eventId) {
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return orderService.create(userId, eventId);
            } catch (StockVersionConflictException e) {
                retryCount.incrementAndGet();
                sleep();
            }
        }
        throw new BusinessException(OrderErrorCode.ORDER_RETRY_EXHAUSTED);
    }

    public long retryCount() {
        return retryCount.get();
    }

    public void resetRetryCount() {
        retryCount.set(0);
    }

    private void sleep() {
        try {
            Thread.sleep(backoff.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(OrderErrorCode.ORDER_RETRY_EXHAUSTED);
        }
    }
}
