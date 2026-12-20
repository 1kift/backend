package io.github.kift.server.api.payment.adapter.in.scheduler;

import io.github.kift.server.api.payment.application.port.in.PaymentUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/** 주문은 만료됐는데 READY로 남은 결제를 PortOne에 확인해 끝낸다. 주문은 바꾸지 않는다. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "kift.payment.close-unfinished.enabled", havingValue = "true", matchIfMissing = true)
public class UnfinishedPaymentScheduler {

    private final PaymentUseCase paymentUseCase;

    @Scheduled(fixedDelayString = "${kift.payment.close-unfinished.interval:1m}")
    public void closeUnfinishedPayments() {
        // READY로 남는 결제가 100건을 넘어도 뒤의 결제까지 확인하도록, 마지막 번호 다음부터 이어서 찾는다.
        List<String> paymentIds = paymentUseCase.findUnfinishedPaymentIds("");
        while (!paymentIds.isEmpty()) {
            for (String paymentId : paymentIds) {
                try {
                    paymentUseCase.closeUnfinished(paymentId);
                } catch (Exception e) {
                    // 한 건이 실패해도 나머지는 계속한다. 실패한 결제는 READY로 남아 다음 주기에 다시 확인한다.
                    log.error("끝나지 않은 결제 처리 실패 paymentId={}", paymentId, e);
                }
            }
            paymentIds = paymentUseCase.findUnfinishedPaymentIds(paymentIds.getLast());
        }
    }
}
