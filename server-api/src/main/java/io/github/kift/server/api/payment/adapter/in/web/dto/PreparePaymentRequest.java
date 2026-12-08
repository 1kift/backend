package io.github.kift.server.api.payment.adapter.in.web.dto;

import jakarta.validation.constraints.NotBlank;

public record PreparePaymentRequest(
        @NotBlank(message ="주문번호는 필수입니다.") String orderNo
) {
}
