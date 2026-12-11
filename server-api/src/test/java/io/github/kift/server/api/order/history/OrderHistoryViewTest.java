package io.github.kift.server.api.order.history;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrderHistoryViewTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 14, 0, 0);

    private long paymentSeq = 0;

    private OrderEntity pendingOrder(LocalDateTime expiredAt) {
        return OrderEntity.pending(1L, 1L, 1, 1_000, expiredAt);
    }

    private OrderEntity paidOrder() {
        OrderEntity order = pendingOrder(NOW.plusMinutes(1));
        order.markPaid();
        return order;
    }

    private OrderEntity expiredOrder() {
        OrderEntity order = pendingOrder(NOW.minusMinutes(1));
        order.expire();
        return order;
    }

    private PaymentEntity payment(PaymentStatus status) {
        PaymentEntity payment = PaymentEntity.ready("payment-" + (++paymentSeq), 1L, 1L, 1_000);
        ReflectionTestUtils.setField(payment, "id", paymentSeq);
        switch (status) {
            case READY -> { }
            case PAID -> payment.markPaid("tx-" + paymentSeq);
            case FAILED -> payment.markFailed("결제창을 닫음");
            case CANCELLED -> payment.markCancelled("tx-" + paymentSeq, "결제 시간이 지나 자동 환불");
        }
        return payment;
    }

    @Test
    void PAID_주문은_결제완료이고_대표_결제는_PAID_결제다() {
        PaymentEntity failed = payment(PaymentStatus.FAILED);
        PaymentEntity paid = payment(PaymentStatus.PAID);

        OrderHistoryView view = OrderHistoryView.of(paidOrder(), List.of(failed, paid), NOW);

        assertThat(view.displayStatus()).isEqualTo(OrderDisplayStatus.PAID);
        assertThat(view.payable()).isFalse();
        assertThat(view.representativePayment()).isSameAs(paid);
    }

    @Test
    void 만료_전_PENDING_주문은_결제대기이고_결제할_수_있다() {
        OrderHistoryView view = OrderHistoryView.of(pendingOrder(NOW.plusSeconds(30)), List.of(), NOW);

        assertThat(view.displayStatus()).isEqualTo(OrderDisplayStatus.AWAITING_PAYMENT);
        assertThat(view.payable()).isTrue();
        assertThat(view.representativePayment()).isNull();
    }

    @Test
    void 만료_전_PENDING_주문에_READY_결제가_있어도_결제대기이고_대표_결제는_없다() {
        OrderHistoryView view = OrderHistoryView.of(
                pendingOrder(NOW.plusSeconds(30)), List.of(payment(PaymentStatus.READY)), NOW);

        assertThat(view.displayStatus()).isEqualTo(OrderDisplayStatus.AWAITING_PAYMENT);
        assertThat(view.payable()).isTrue();
        assertThat(view.representativePayment()).isNull();
    }

    @Test
    void 만료_시각이_된_PENDING_주문은_스케줄러_처리_전이어도_만료다() {
        OrderHistoryView view = OrderHistoryView.of(pendingOrder(NOW), List.of(), NOW);

        assertThat(view.displayStatus()).isEqualTo(OrderDisplayStatus.EXPIRED);
        assertThat(view.payable()).isFalse();
        assertThat(view.representativePayment()).isNull();
    }

    @Test
    void FAILED_결제만_있는_EXPIRED_주문은_만료이고_대표_결제는_없다() {
        OrderHistoryView view = OrderHistoryView.of(expiredOrder(), List.of(payment(PaymentStatus.FAILED)), NOW);

        assertThat(view.displayStatus()).isEqualTo(OrderDisplayStatus.EXPIRED);
        assertThat(view.payable()).isFalse();
        assertThat(view.representativePayment()).isNull();
    }

    @Test
    void CANCELLED_결제가_있는_EXPIRED_주문은_환불됨이다() {
        PaymentEntity cancelled = payment(PaymentStatus.CANCELLED);

        OrderHistoryView view = OrderHistoryView.of(expiredOrder(), List.of(cancelled), NOW);

        assertThat(view.displayStatus()).isEqualTo(OrderDisplayStatus.REFUNDED);
        assertThat(view.payable()).isFalse();
        assertThat(view.representativePayment()).isSameAs(cancelled);
    }

    @Test
    void 만료가_지난_PENDING_주문에_CANCELLED_결제가_있으면_스케줄러_처리_전이어도_환불됨이다() {
        PaymentEntity cancelled = payment(PaymentStatus.CANCELLED);

        OrderHistoryView view = OrderHistoryView.of(pendingOrder(NOW.minusSeconds(10)), List.of(cancelled), NOW);

        assertThat(view.displayStatus()).isEqualTo(OrderDisplayStatus.REFUNDED);
        assertThat(view.payable()).isFalse();
        assertThat(view.representativePayment()).isSameAs(cancelled);
    }

    @Test
    void CANCELLED_결제가_여러_건이면_가장_최근_결제가_대표_결제다() {
        PaymentEntity older = payment(PaymentStatus.CANCELLED);
        PaymentEntity newer = payment(PaymentStatus.CANCELLED);

        OrderHistoryView view = OrderHistoryView.of(expiredOrder(), List.of(newer, older), NOW);

        assertThat(view.representativePayment()).isSameAs(newer);
    }
}
