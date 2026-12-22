package io.github.kift.server.api.order.dto;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.server.api.order.history.OrderDisplayStatus;
import io.github.kift.server.api.order.history.OrderHistoryView;

import java.time.LocalDateTime;

/**
 * 주문 상세.
 *
 * @param expiredAt   결제 기한. 화면은 displayStatus 가 AWAITING_PAYMENT 일 때만 쓴다.
 * @param eventId     이벤트 외부 식별자(UUID). 이벤트를 찾지 못하면 null
 * @param productName 이벤트나 상품을 찾지 못하면 null
 * @param unitPrice   주문 시점 단가 (totalPrice / quantity). 이벤트 가격이 나중에 바뀌어도 그대로다.
 * @param payment     대표 결제. 결제 대기·기한 만료면 null
 */
public record OrderDetailResponse(
        String orderNo,
        LocalDateTime orderedAt,
        OrderDisplayStatus displayStatus,
        boolean payable,
        LocalDateTime expiredAt,
        String eventId,
        String productName,
        int unitPrice,
        int quantity,
        int totalPrice,
        OrderPaymentResponse payment
) {

    public static OrderDetailResponse of(OrderEntity order, String eventId, String productName, OrderHistoryView view) {
        return new OrderDetailResponse(
                order.getOrderNo(),
                order.getCreatedAt(),
                view.displayStatus(),
                view.payable(),
                order.getExpiredAt(),
                eventId,
                productName,
                order.getTotalPrice() / order.getQuantity(),
                order.getQuantity(),
                order.getTotalPrice(),
                OrderPaymentResponse.from(view.representativePayment())
        );
    }
}
