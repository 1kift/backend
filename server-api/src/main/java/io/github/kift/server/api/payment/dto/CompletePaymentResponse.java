package io.github.kift.server.api.payment.dto;

import io.github.kift.domain.payment.entity.PaymentStatus;

public record CompletePaymentResponse(
        String paymentId,
        String orderNo,
        PaymentStatus status
) {
}
