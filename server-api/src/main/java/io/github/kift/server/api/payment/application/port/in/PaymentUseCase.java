package io.github.kift.server.api.payment.application.port.in;

public interface PaymentUseCase {
    PreparedPayment prepare(String orderNo, Long userId);

    PaymentResult complete(String paymentId, Long userId);

    void receiveWebhook(PaidWebhook webhook);
}
