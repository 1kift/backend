package io.github.kift.server.api.order.facade;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.redis.RedisStockService;
import io.github.kift.server.api.order.service.OrderService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 4단계 ②: Lua 스크립트. 적재 확인, 참여 여부 확인, 재고 확인, 차감을 Redis 안에서 한 번에 한다.
 *
 * <p>Redis는 스크립트를 실행하는 동안 다른 명령을 끼워 넣지 않는다.
 * 그래서 "확인 → 차감"이 원자적이고, 재고가 부족하면 아무것도 바꾸지 않는다.
 * DECR처럼 음수로 내려갔다가 되돌리는 일이 없고, 키가 없을 때 음수 키를 만들지도 않는다.
 *
 * <p>참여자 SET: 같은 계정이 첫 주문 커밋 전에 동시에 여러 번 눌러도, 첫 요청만 재고를 줄이고
 * 나머지는 재고를 건드리지 않고 ALREADY_ORDERED로 끝난다. 참여자 SET이 없으면 그 요청들이 보상 전까지
 * 재고를 차지해, 다른 사람이 재고가 남았는데도 품절 응답을 받는다 (docs/order/one-order-per-user.md 3-3).
 */
@Component
@ConditionalOnProperty(name = "kift.order.redis-stock.enabled", havingValue = "true")
public class RedisLuaOrderFacade extends RedisStockOrderFacade {

    public RedisLuaOrderFacade(OrderService orderService, RedisStockService stockService) {
        super(orderService, stockService);
    }

    @Override
    protected void reserveInRedis(Long userId, String eventId, int quantity) {
        long result = stockService.tryReserveByLua(eventId, userId, quantity);

        if (result == RedisStockService.NOT_LOADED) {
            throw new BusinessException(OrderErrorCode.STOCK_NOT_LOADED);
        }
        if (result == RedisStockService.ALREADY_PARTICIPATED) {
            throw new BusinessException(OrderErrorCode.ALREADY_ORDERED);
        }
        if (result == RedisStockService.NOT_ENOUGH) {
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }
    }

    /**
     * DB가 ALREADY_ORDERED로 거절했다면 이 계정은 DB에 유효한 주문이 있다. Redis 참여자 SET이 DB와 어긋나 있던 것이므로
     * 참여자로 남겨 두고 재고만 되돌린다 (다음 요청부터는 Redis에서 바로 걸린다). 다른 이유라면 참여 자리를 반납한다.
     */
    @Override
    protected void releaseInRedis(Long userId, String eventId, int quantity, RuntimeException cause) {
        if (cause instanceof BusinessException be && be.getErrorCode() == OrderErrorCode.ALREADY_ORDERED) {
            stockService.increment(eventId, quantity);
            return;
        }
        stockService.release(eventId, userId, quantity);
    }
}
