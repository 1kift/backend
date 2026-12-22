package io.github.kift.server.api.order.facade;

import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.redis.RedisStockService;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 4단계 공통: Redis 재고를 먼저 원자적으로 줄이고, 통과한 요청만 DB 트랜잭션(OrderService.create)으로 보낸다.
 *
 * <pre>
 * Redis 차감 ─ 실패 → OUT_OF_STOCK (DB에 가지 않음)
 *    │ 성공
 * orderService.create()  (DB 재고 차감 + 주문 저장, 한 트랜잭션)
 *    │ 예외 → DB는 롤백됨 → Redis 재고도 되돌린다 (보상)
 * </pre>
 *
 * <p>락이 없다. 같은 이벤트의 요청도 Redis 차감이 끝나면 서로 기다리지 않는다.
 * @Transactional을 붙이지 않는다. 보상은 DB 롤백이 끝난 뒤에 해야 한다.
 *
 * <p>한계: Redis 차감 뒤 DB 커밋 전에 서버가 죽으면 보상이 실행되지 않아 Redis 재고가 줄어든 채 남는다.
 * 초과 판매가 아니라 덜 파는 쪽이지만, Redis와 DB 재고를 맞추는 대사 작업이 필요하다.
 */
public abstract class RedisStockOrderFacade implements OrderCreator {

    protected final OrderService orderService;
    protected final RedisStockService stockService;

    /** 관찰용: DB 트랜잭션이 실패해서 Redis 재고를 되돌린 횟수 */
    private final AtomicLong restoreCount = new AtomicLong();

    protected RedisStockOrderFacade(OrderService orderService, RedisStockService stockService) {
        this.orderService = orderService;
        this.stockService = stockService;
    }

    @Override
    public OrderCreateResponse create(Long userId, String eventId) {
        int quantity = OrderService.ORDER_QUANTITY;

        reserveInRedis(userId, eventId, quantity);              // 실패하면 여기서 예외 (DB에 가지 않음)
        try {
            return orderService.create(userId, eventId);
        } catch (RuntimeException e) {
            releaseInRedis(userId, eventId, quantity, e);       // DB가 롤백됐으니 Redis도 되돌린다
            restoreCount.incrementAndGet();
            throw e;
        }
    }

    /** Redis 재고를 quantity만큼 줄인다. 줄이지 못하면 BusinessException을 던지고, 아무것도 바꾸지 않은 상태여야 한다. */
    protected abstract void reserveInRedis(Long userId, String eventId, int quantity);

    /** reserveInRedis가 바꾼 것을 되돌린다 (보상). cause는 DB 트랜잭션이 실패한 이유다. 기본은 재고만 되돌린다. */
    protected void releaseInRedis(Long userId, String eventId, int quantity, RuntimeException cause) {
        stockService.increment(eventId, quantity);
    }

    public long restoreCount() {
        return restoreCount.get();
    }

    public void resetCounters() {
        restoreCount.set(0);
    }
}
