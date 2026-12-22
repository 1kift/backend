package io.github.kift.server.api.order.stock;

import io.github.kift.domain.event.entity.EventEntity;

/**
 * 이벤트 재고 선점 전략.
 * 단계별로 구현체를 추가해(synchronized, 비관적 락, 낙관적 락, 조건부 UPDATE, Redis ...) 같은 동시성 테스트로 비교한다.
 *
 * <p>계약: 호출자(OrderService.create)의 트랜잭션 안에서 실행된다.
 * 성공하면 재고가 quantity만큼 줄어든 이벤트를 돌려주고, 재고가 부족하면 OUT_OF_STOCK, 이벤트가 없으면 EVENT_NOT_FOUND
 * BusinessException을 던진다.
 */
public interface StockReserver {

    EventEntity reserve(String eventId, int quantity);
}
