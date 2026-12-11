package io.github.kift.server.api.order.dto;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.server.api.order.history.OrderDisplayStatus;
import io.github.kift.server.api.order.history.OrderHistoryView;

import java.time.LocalDateTime;

/**
 * 주문 확인(결제 전) 화면.
 *
 * @param productName      이벤트나 상품을 찾지 못하면 null
 * @param unitPrice        주문 시점 단가 (totalPrice / quantity)
 * @param totalPrice       결제할 금액
 * @param payable          true 일 때만 결제하기 버튼을 보여 준다
 * @param expiredAt        결제 기한
 * @param serverTime       응답 시점의 서버 시각. 남은 시간은 expiredAt - serverTime 으로 계산한다 (클라이언트 시계 오차 보정).
 * @param pendingPaymentId 결제창을 열었다 닫은 READY 결제. 있으면 결제하기 전에 결제 확인(POST /payments/complete)부터 한다.
 * @param buyer            구매자를 찾지 못하면 null
 */
public record OrderCheckoutResponse(
        String orderNo,
        LocalDateTime orderedAt,
        String productName,
        int unitPrice,
        int quantity,
        int totalPrice,
        OrderDisplayStatus displayStatus,
        boolean payable,
        LocalDateTime expiredAt,
        LocalDateTime serverTime,
        String pendingPaymentId,
        OrderBuyerResponse buyer
) {

    public static OrderCheckoutResponse of(OrderEntity order, String productName, OrderHistoryView view,
                                           LocalDateTime serverTime, String pendingPaymentId, OrderBuyerResponse buyer) {
        return new OrderCheckoutResponse(
                order.getOrderNo(),
                order.getCreatedAt(),
                productName,
                order.getTotalPrice() / order.getQuantity(),
                order.getQuantity(),
                order.getTotalPrice(),
                view.displayStatus(),
                view.payable(),
                order.getExpiredAt(),
                serverTime,
                pendingPaymentId,
                buyer
        );
    }
}
