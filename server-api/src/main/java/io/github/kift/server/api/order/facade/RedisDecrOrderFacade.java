package io.github.kift.server.api.order.facade;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.redis.RedisStockService;
import io.github.kift.server.api.order.service.OrderService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 4단계 ①: DECR. 먼저 줄이고, 결과가 음수면 되돌린다.
 *
 * <p>DECRBY는 원자적이라 두 요청이 같은 값을 받는 일은 없다. 그래서 결과가 0 이상인 요청은 정확히 재고 수만큼이다.
 * 다만 재고가 바닥난 뒤의 요청도 일단 값을 줄이므로 재고가 잠깐 음수가 되고, 그만큼 INCRBY로 되돌려야 한다.
 *
 * <p>한계:
 * <ul>
 *   <li>DECR은 키가 없으면 0에서 시작해 -1을 만든다. 그래서 먼저 exists로 적재 여부를 확인하는데,
 *       확인과 DECR 사이는 원자적이지 않다 (그 사이에 키가 지워지면 음수 키가 생긴다).</li>
 *   <li>음수 구간에서 Redis를 읽는 쪽(모니터링 등)은 잘못된 재고를 본다.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "kift.order.redis-stock.enabled", havingValue = "true")
public class RedisDecrOrderFacade extends RedisStockOrderFacade {

    /** 관찰용: DECR 결과가 음수여서 되돌린 횟수 */
    private final AtomicLong negativeCount = new AtomicLong();

    public RedisDecrOrderFacade(OrderService orderService, RedisStockService stockService) {
        super(orderService, stockService);
    }

    @Override
    protected void reserveInRedis(Long userId, String eventId, int quantity) {
        if (!stockService.exists(eventId)) {
            throw new BusinessException(OrderErrorCode.STOCK_NOT_LOADED);
        }

        long remaining = stockService.decrement(eventId, quantity);
        if (remaining < 0) {
            stockService.increment(eventId, quantity);   // 너무 줄인 만큼 되돌린다
            negativeCount.incrementAndGet();
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }
    }

    public long negativeCount() {
        return negativeCount.get();
    }

    @Override
    public void resetCounters() {
        super.resetCounters();
        negativeCount.set(0);
    }
}
