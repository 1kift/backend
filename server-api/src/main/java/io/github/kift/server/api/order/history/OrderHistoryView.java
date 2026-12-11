package io.github.kift.server.api.order.history;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * 주문 내역(목록·상세)에 보여 줄 표시 상태, 결제하기 가능 여부, 대표 결제.
 *
 * @param representativePayment PAID 결제, 없으면 가장 최근 CANCELLED 결제, 둘 다 없으면 null.
 *                              READY·FAILED 결제는 돈이 움직이지 않았으므로 보여 주지 않는다.
 */
public record OrderHistoryView(OrderDisplayStatus displayStatus, boolean payable, PaymentEntity representativePayment) {

    public static OrderHistoryView of(OrderEntity order, List<PaymentEntity> payments, LocalDateTime now) {
        PaymentEntity representative = representativePayment(payments);

        return switch (order.getStatus()) {
            case PAID -> new OrderHistoryView(OrderDisplayStatus.PAID, false, representative);
            // 스케줄러가 EXPIRED로 바꾸기 전(최대 30초)에도 만료로 본다. PaymentService.prepare와 같은 기준.
            case PENDING -> order.getExpiredAt().isAfter(now)
                    ? new OrderHistoryView(OrderDisplayStatus.AWAITING_PAYMENT, true, null)
                    : expired(representative);
            case EXPIRED -> expired(representative);
        };
    }

    private static OrderHistoryView expired(PaymentEntity representative) {
        if (representative != null && representative.getPaymentStatus() == PaymentStatus.CANCELLED) {
            return new OrderHistoryView(OrderDisplayStatus.REFUNDED, false, representative);
        }
        return new OrderHistoryView(OrderDisplayStatus.EXPIRED, false, null);
    }

    private static PaymentEntity representativePayment(List<PaymentEntity> payments) {
        return payments.stream()
                .filter(p -> p.getPaymentStatus() == PaymentStatus.PAID)
                .findFirst()
                .or(() -> payments.stream()
                        .filter(p -> p.getPaymentStatus() == PaymentStatus.CANCELLED)
                        .max(Comparator.comparing(PaymentEntity::getId)))
                .orElse(null);
    }
}
