package io.github.kift.server.api.payment.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.payment.dto.PreparePaymentRequest;
import io.github.kift.server.api.payment.dto.PreparePaymentResponse;
import io.github.kift.server.api.payment.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/payments") //POST www.google.com/api/v1/payments HTTP METHOD
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping
    public ApiResponse<PreparePaymentResponse> prepare(
            @Valid @RequestBody PreparePaymentRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
            ) {
        return ApiResponse.ok(paymentService.prepare(request.orderNo(), principal.getUser().getId()));
    }
}
