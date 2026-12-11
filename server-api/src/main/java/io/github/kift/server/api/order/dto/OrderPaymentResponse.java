package io.github.kift.server.api.order.dto;

import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;

import java.time.LocalDateTime;

/**
 * 주문 상세의 결제 정보. OrderHistoryView 가 고른 대표 결제(PAID 또는 CANCELLED)만 보여 준다.
 *
 * @param processedAt  결제 또는 환불 시각. 별도 컬럼이 없어 상태가 마지막으로 바뀐 시각(updatedAt)을 쓴다.
 * @param refundReason CANCELLED 일 때 환불 사유, 그 외에는 null
 */
public record OrderPaymentResponse(
        String paymentId,
        PaymentStatus status,
        int amount,
        String payMethod,
        LocalDateTime processedAt,
        String refundReason
) {

    // 대표 결제가 없으면 null
    public static OrderPaymentResponse from(PaymentEntity payment) {
        if (payment == null) {
            return null;
        }
        return new OrderPaymentResponse(
                payment.getPaymentId(),
                payment.getPaymentStatus(),
                payment.getAmount(),
                payment.getPayMethod(),
                payment.getUpdatedAt(),
                payment.getPaymentStatus() == PaymentStatus.CANCELLED ? payment.getErrorMessage() : null
        );
    }
}
