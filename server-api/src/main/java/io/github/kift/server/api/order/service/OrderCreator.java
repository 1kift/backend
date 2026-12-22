package io.github.kift.server.api.order.service;

import io.github.kift.server.api.order.dto.OrderCreateResponse;

/**
 * 주문 생성 진입점. OrderService와 모든 Facade가 구현한다.
 *
 * <p>컨트롤러는 이 인터페이스만 본다. 어떤 구현을 쓸지는 kift.order.entry로 고른다 (OrderEntryConfig).
 */
public interface OrderCreator {

    OrderCreateResponse create(Long userId, String eventId);
}
