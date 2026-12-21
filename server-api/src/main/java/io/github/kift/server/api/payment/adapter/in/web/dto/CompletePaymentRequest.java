package io.github.kift.server.api.payment.adapter.in.web.dto;

import jakarta.validation.constraints.NotBlank;

public record CompletePaymentRequest(
        @NotBlank(message = "결제 ID는 필수입니다.") String paymentId,
        String code
) {
    public boolean hasPgError() {
        return "FAILURE_TYPE_PG".equals(code);
    }
}
