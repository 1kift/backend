package io.github.kift.server.api.payment.adapter.in.web.dto;

import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.server.api.payment.application.port.in.PaymentResult;

public record CompletePaymentResponse(
        String paymentId,
        String orderNo,
        PaymentStatus status
) {
    public static CompletePaymentResponse from(PaymentResult result) {
        return new CompletePaymentResponse(result.paymentId(), result.orderNo(), result.status());
    }
}
