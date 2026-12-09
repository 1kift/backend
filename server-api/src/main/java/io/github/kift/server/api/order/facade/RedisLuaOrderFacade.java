package io.github.kift.server.api.order.facade;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.redis.RedisStockService;
import io.github.kift.server.api.order.service.OrderService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 4단계 ②: Lua 스크립트. 적재 확인, 재고 확인, 차감을 Redis 안에서 한 번에 한다.
 *
 * <p>Redis는 스크립트를 실행하는 동안 다른 명령을 끼워 넣지 않는다.
 * 그래서 "확인 → 차감"이 원자적이고, 재고가 부족하면 아무것도 바꾸지 않는다.
 * DECR처럼 음수로 내려갔다가 되돌리는 일이 없고, 키가 없을 때 음수 키를 만들지도 않는다.
 */
@Component
@ConditionalOnProperty(name = "kift.order.redis-stock.enabled", havingValue = "true")
public class RedisLuaOrderFacade extends RedisStockOrderFacade {

    public RedisLuaOrderFacade(OrderService orderService, RedisStockService stockService) {
        super(orderService, stockService);
    }

    @Override
    protected void reserveInRedis(String eventId, int quantity) {
        long result = stockService.tryDecreaseByLua(eventId, quantity);

        if (result == RedisStockService.NOT_LOADED) {
            throw new BusinessException(OrderErrorCode.STOCK_NOT_LOADED);
        }
        if (result == RedisStockService.NOT_ENOUGH) {
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }
    }
}
