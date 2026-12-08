package io.github.kift.server.api.payment.application.port.in;

import io.github.kift.domain.payment.entity.PaymentStatus;

public record PaymentResult(
        String paymentId,
        String orderNo,
        PaymentStatus status
) {
}
