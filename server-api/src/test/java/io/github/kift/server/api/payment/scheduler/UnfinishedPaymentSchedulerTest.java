package io.github.kift.server.api.payment.scheduler;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.server.api.payment.adapter.in.scheduler.UnfinishedPaymentScheduler;
import io.github.kift.server.api.payment.application.port.in.PaymentUseCase;
import io.github.kift.server.api.payment.application.port.out.GatewayPayment;
import io.github.kift.server.api.payment.application.port.out.PaymentGateway;
import io.github.kift.server.api.support.ApiTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 스케줄러 빈은 테스트에서 꺼져 있으므로 직접 만들어 한 번씩 호출한다. */
class UnfinishedPaymentSchedulerTest extends ApiTest {

    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired PaymentUseCase paymentUseCase;

    @MockitoBean PaymentGateway paymentGateway;

    @Value("${portone.store-id}") String storeId;

    private UnfinishedPaymentScheduler scheduler;

    @BeforeEach
    void createScheduler() {
        scheduler = new UnfinishedPaymentScheduler(paymentUseCase);
    }

    @Test
    void 내지_않은_결제는_FAILED로_끝낸다() {
        givenReadyPaymentOfOrderExpiredMinutesAgo(11);
        when(paymentGateway.getPayment("payment-1")).thenReturn(new GatewayPayment.NotPaid());

        scheduler.closeUnfinishedPayments();

        assertThat(paymentStatus()).isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    void 돈을_낸_결제는_환불하고_주문은_그대로_둔다() {
        OrderEntity order = givenReadyPaymentOfOrderExpiredMinutesAgo(11);
        when(paymentGateway.getPayment("payment-1")).thenReturn(paid());

        scheduler.closeUnfinishedPayments();

        verify(paymentGateway).refund("payment-1", "주문이 만료되어 자동 환불");
        assertThat(paymentStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.EXPIRED);
    }

    @Test
    void 포트원_조회에_실패하면_READY로_두고_다음_주기에_다시_확인한다() {
        givenReadyPaymentOfOrderExpiredMinutesAgo(11);
        when(paymentGateway.getPayment("payment-1"))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY))
                .thenReturn(new GatewayPayment.NotPaid());

        scheduler.closeUnfinishedPayments();
        assertThat(paymentStatus()).isEqualTo(PaymentStatus.READY);

        scheduler.closeUnfinishedPayments();
        assertThat(paymentStatus()).isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    void 환불이_완료되지_않으면_READY로_두고_다음_주기에_다시_환불한다() {
        givenReadyPaymentOfOrderExpiredMinutesAgo(11);
        when(paymentGateway.getPayment("payment-1")).thenReturn(paid());
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY)).doNothing()
                .when(paymentGateway).refund("payment-1", "주문이 만료되어 자동 환불");

        scheduler.closeUnfinishedPayments();
        assertThat(paymentStatus()).isEqualTo(PaymentStatus.READY);

        scheduler.closeUnfinishedPayments();
        assertThat(paymentStatus()).isEqualTo(PaymentStatus.CANCELLED);
    }

    @Test
    void 승인_대기_중인_결제는_READY로_두고_나중에_결제되면_환불한다() {
        givenReadyPaymentOfOrderExpiredMinutesAgo(11);
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.Unsettled("PayPendingPayment"))
                .thenReturn(paid());

        scheduler.closeUnfinishedPayments();
        assertThat(paymentStatus()).isEqualTo(PaymentStatus.READY);

        scheduler.closeUnfinishedPayments();
        verify(paymentGateway).refund("payment-1", "주문이 만료되어 자동 환불");
        assertThat(paymentStatus()).isEqualTo(PaymentStatus.CANCELLED);
    }

    @Test
    void 앞의_100건이_계속_실패해도_뒤의_결제를_확인한다() {
        for (int i = 0; i < 100; i++) givenReadyPaymentOfOrderExpiredMinutesAgo(11, "payment-0-%03d".formatted(i));
        givenReadyPaymentOfOrderExpiredMinutesAgo(11);   // 번호 순으로 101번째
        when(paymentGateway.getPayment(startsWith("payment-0-")))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        when(paymentGateway.getPayment("payment-1")).thenReturn(paid());

        scheduler.closeUnfinishedPayments();

        verify(paymentGateway).refund("payment-1", "주문이 만료되어 자동 환불");
    }

    @Test
    void 만료된_지_10분이_안_된_주문의_결제는_아직_확인하지_않는다() {
        givenReadyPaymentOfOrderExpiredMinutesAgo(9);

        scheduler.closeUnfinishedPayments();

        assertThat(paymentStatus()).isEqualTo(PaymentStatus.READY);
        verifyNoInteractions(paymentGateway);
    }

    private OrderEntity givenReadyPaymentOfOrderExpiredMinutesAgo(int minutes) {
        return givenReadyPaymentOfOrderExpiredMinutesAgo(minutes, "payment-1");
    }

    private OrderEntity givenReadyPaymentOfOrderExpiredMinutesAgo(int minutes, String paymentId) {
        OrderEntity order = OrderEntity.pending(USER_ID, 20L, 1, 1_000, LocalDateTime.now().minusMinutes(minutes));
        order.expire();
        orders.save(order);
        payments.save(PaymentEntity.ready(paymentId, order.getId(), USER_ID, 1_000));
        return order;
    }

    private GatewayPayment.Paid paid() {
        return new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now());
    }

    private PaymentStatus paymentStatus() {
        return payments.findAll().getFirst().getPaymentStatus();
    }
}
