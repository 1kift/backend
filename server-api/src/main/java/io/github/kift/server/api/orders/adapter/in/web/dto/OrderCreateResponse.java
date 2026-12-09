package io.github.kift.server.api.order.dto;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;

import java.time.LocalDateTime;

/**
 * 주문 생성 응답. 내부 PK(id, eventId, userId)는 노출하지 않고 orderNo 를 외부 식별자로 쓴다.
 * expiredAt 까지 결제하지 않으면 주문이 만료되므로, 프론트는 이 값으로 남은 결제 시간을 보여 준다.
 */
public record OrderCreateResponse(
        String orderNo,
        OrderStatus status,
        int totalPrice,
        LocalDateTime expiredAt
) {

    public static OrderCreateResponse from(OrderEntity order) {
        return new OrderCreateResponse(
                order.getOrderNo(),
                order.getStatus(),
                order.getTotalPrice(),
                order.getExpiredAt()
        );
    }
}
