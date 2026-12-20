package io.github.kift.server.api.payment.adapter.out.portone;

import io.github.kift.server.api.payment.application.port.out.GatewayPayment;
import io.github.kift.server.api.payment.application.port.out.PaymentGateway;
import io.portone.sdk.server.errors.PaymentNotFoundException;
import io.portone.sdk.server.payment.CancelledPayment;
import io.portone.sdk.server.payment.FailedPayment;
import io.portone.sdk.server.payment.PaidPayment;
import io.portone.sdk.server.payment.Payment;
import io.portone.sdk.server.payment.PaymentClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class PortOnePaymentAdapter implements PaymentGateway {

    // 포트원이 응답하지 않을 때 스케줄러와 요청이 계속 기다리지 않게 제한한다.
    private static final long TIMEOUT_SECONDS = 10;

    private final PaymentClient portOne;

    @Override
    public GatewayPayment getPayment(String paymentId) {
        Payment actual;
        try {
            actual = portOne.getPayment(paymentId).orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof PaymentNotFoundException) return new GatewayPayment.NotPaid();   // 결제창을 닫아 PortOne에 기록이 없음
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "포트원 결제 조회에 실패했습니다.", e);
        }

        if (actual instanceof CancelledPayment cancelled) {
            return new GatewayPayment.Cancelled(cancelled.getTransactionId());
        }
        if(actual instanceof FailedPayment failed) {
            String reason = failed.getFailure() == null ? null : failed.getFailure().getReason();
            return new GatewayPayment.Failed(reason == null ? "포트원 결제 실패" : reason);
        }

        if (actual instanceof PaidPayment paid) {
            return new GatewayPayment.Paid(
                    paid.getTransactionId(),
                    paid.getAmount().getTotal(),
                    paid.getCurrency().getValue(),
                    paid.getStoreId(),
                    paid.getPaidAt()
            );
        }
        return new GatewayPayment.NotPaid();
    }

    @Override
    public void refund(String paymentId, String reason) {
        try {
            portOne.cancelPayment(paymentId, null, null, null, reason,
                    null, null, null, null, null, null).orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
        } catch (CompletionException e) {
            log.error("자동 환불 실패 paymentId={} reason={} (포트원 콘솔에서 직접 취소 필요할 수 있음)",
                    paymentId, reason, e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "결제를 환불하지 못했습니다.", e);
        }
    }
}
