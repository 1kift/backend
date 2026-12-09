package io.github.kift.server.api.payment.application.port.out;

public interface PaymentGateway {
    GatewayPayment getPayment(String paymentId);

    /** 전액 환불한다. 실패하면 예외를 던진다. */
    void refund(String paymentId, String reason);
}
