package io.github.kift.server.api.payment.adapter;

import io.github.kift.server.api.payment.adapter.out.portone.PortOnePaymentAdapter;
import io.github.kift.server.api.payment.application.port.out.GatewayPayment;
import io.portone.sdk.server.payment.CancelPaymentResponse;
import io.portone.sdk.server.payment.FailedPaymentCancellation;
import io.portone.sdk.server.payment.PartialCancelledPayment;
import io.portone.sdk.server.payment.PayPendingPayment;
import io.portone.sdk.server.payment.Payment;
import io.portone.sdk.server.payment.PaymentCancellation;
import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.payment.ReadyPayment;
import io.portone.sdk.server.payment.RequestedPaymentCancellation;
import io.portone.sdk.server.payment.SucceededPaymentCancellation;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 포트원의 응답 중 무엇을 "내지 않음"과 "환불 완료"로 볼지 확인한다. */
class PortOnePaymentAdapterTest {

    private final PaymentClient portOne = mock(PaymentClient.class);
    private final PortOnePaymentAdapter adapter = new PortOnePaymentAdapter(portOne);

    @Test
    void 결제창만_연_결제는_내지_않은_것으로_본다() {
        assertThat(lookUp(mock(ReadyPayment.class))).isInstanceOf(GatewayPayment.NotPaid.class);
    }

    @Test
    void 승인_대기와_부분_취소는_내지_않은_것으로_보지_않는다() {
        assertThat(lookUp(mock(PayPendingPayment.class))).isInstanceOf(GatewayPayment.Unsettled.class);
        assertThat(lookUp(mock(PartialCancelledPayment.class))).isInstanceOf(GatewayPayment.Unsettled.class);
    }

    @Test
    void 환불은_완료됐을_때만_성공으로_본다() {
        assertThatCode(() -> refund(mock(SucceededPaymentCancellation.class))).doesNotThrowAnyException();
        assertThatThrownBy(() -> refund(mock(RequestedPaymentCancellation.class))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refund(mock(FailedPaymentCancellation.class))).isInstanceOf(ResponseStatusException.class);
    }

    private void refund(PaymentCancellation result) {
        CancelPaymentResponse response = mock(CancelPaymentResponse.class);
        when(response.getCancellation()).thenReturn(result);
        when(portOne.cancelPayment(eq("payment-1"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(response));
        adapter.refund("payment-1", "테스트 환불");
    }

    private GatewayPayment lookUp(Payment payment) {
        when(portOne.getPayment("payment-1")).thenReturn(CompletableFuture.completedFuture(payment));
        return adapter.getPayment("payment-1");
    }
}
