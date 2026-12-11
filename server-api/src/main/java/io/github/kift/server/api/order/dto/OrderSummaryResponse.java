package io.github.kift.server.api.order.dto;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.server.api.order.history.OrderDisplayStatus;
import io.github.kift.server.api.order.history.OrderHistoryView;

import java.time.LocalDateTime;

/**
 * 주문 내역 목록의 한 줄.
 *
 * @param productName 이벤트나 상품을 찾지 못하면 null
 * @param expiredAt   결제 기한. 화면은 displayStatus 가 AWAITING_PAYMENT 일 때만 쓴다.
 */
public record OrderSummaryResponse(
        String orderNo,
        String productName,
        int quantity,
        int totalPrice,
        OrderDisplayStatus displayStatus,
        boolean payable,
        LocalDateTime orderedAt,
        LocalDateTime expiredAt
) {

    public static OrderSummaryResponse of(OrderEntity order, String productName, OrderHistoryView view) {
        return new OrderSummaryResponse(
                order.getOrderNo(),
                productName,
                order.getQuantity(),
                order.getTotalPrice(),
                view.displayStatus(),
                view.payable(),
                order.getCreatedAt(),
                order.getExpiredAt()
        );
    }
}
