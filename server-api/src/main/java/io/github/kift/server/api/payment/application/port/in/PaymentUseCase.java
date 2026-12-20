package io.github.kift.server.api.payment.application.port.in;

import java.util.List;

public interface PaymentUseCase {
    PreparedPayment prepare(String orderNo, Long userId);

    PaymentResult complete(String paymentId, Long userId);

    void receiveWebhook(PaidWebhook webhook);

    /** 주문이 만료되고 10분이 지났는데 READY로 남은 결제 번호. 한 번에 최대 100건. */
    List<String> findUnfinishedPaymentIds();

    /** 주문이 만료된 뒤에도 READY인 결제를 끝낸다. PortOne 조회나 환불에 실패하면 예외를 던진다. */
    void closeUnfinished(String paymentId);
}
