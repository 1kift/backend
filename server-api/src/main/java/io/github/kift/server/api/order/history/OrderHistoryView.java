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
            // 결제 완료: 결제가 성공해서 주문이 PAID가 됐다. 대표 결제는 PAID 결제.
            case PAID -> new OrderHistoryView(OrderDisplayStatus.PAID, false, representative);
            // 스케줄러가 EXPIRED로 바꾸기 전(최대 30초)에도 만료로 본다. PaymentService.prepare와 같은 기준.
            case PENDING -> order.getExpiredAt().isAfter(now)
                    // 결제 대기: 아직 결제 기한 전이라 결제하기 버튼을 보여 준다.
                    // READY(결제창만 연 상태)·FAILED 결제가 있어도 돈이 움직이지 않았으므로 대표 결제는 없다.
                    ? new OrderHistoryView(OrderDisplayStatus.AWAITING_PAYMENT, true, null)
                    // 결제 기한이 지났지만 스케줄러가 아직 EXPIRED로 바꾸지 않은 주문: 만료와 같게 판정한다.
                    : expired(representative);
            // 스케줄러가 만료 처리한 주문.
            case EXPIRED -> expired(representative);
        };
    }

    private static OrderHistoryView expired(PaymentEntity representative) {
        // 환불됨: 결제는 됐지만 자동 환불된 주문 (만료 뒤 도착한 결제, 금액 불일치 등).
        // 주문은 PAID가 되지 못하고 만료된다. 대표 결제는 가장 최근 CANCELLED 결제.
        if (representative != null && representative.getPaymentStatus() == PaymentStatus.CANCELLED) {
            return new OrderHistoryView(OrderDisplayStatus.REFUNDED, false, representative);
        }
        // 기한 만료: 결제 없이(또는 FAILED·READY 결제만 남긴 채) 결제 기한이 지났다. 보여 줄 결제가 없다.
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
