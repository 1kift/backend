package io.github.kift.server.api.payment.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.payment.dto.CompletePaymentRequest;
import io.github.kift.server.api.payment.dto.CompletePaymentResponse;
import io.github.kift.server.api.payment.dto.PaidPaymentWebhookDto;
import io.github.kift.server.api.payment.dto.PreparePaymentRequest;
import io.github.kift.server.api.payment.dto.PreparePaymentResponse;
import io.github.kift.server.api.payment.service.PaymentService;
import io.portone.sdk.server.errors.WebhookVerificationException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/payments") //POST www.google.com/api/v1/payments HTTP METHOD
@RequiredArgsConstructor
@Slf4j
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping
    public ApiResponse<PreparePaymentResponse> prepare(
            @Valid @RequestBody PreparePaymentRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
            ) {
        return ApiResponse.ok(paymentService.prepare(request.orderNo(), principal.getUser().getId()));
    }

    @PostMapping("/complete")
    public ApiResponse<CompletePaymentResponse> complete(
            @Valid @RequestBody CompletePaymentRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
    ) {
        return ApiResponse.ok(paymentService.complete(request.paymentId(), principal.getUser().getId()));
    }

    @PostMapping("/webhook")
    public ApiResponse<PaidPaymentWebhookDto> receiveWebhook(
            @RequestBody String rawBody,
            @RequestHeader HttpHeaders headers
    ) throws WebhookVerificationException {
        // test확인
        log.info("Receive Webhook Request: {}", rawBody);

        var paidWebhook = paymentService.receiveWebhook(rawBody, headers);
        return ApiResponse.ok(paidWebhook.orElse(null));
    }
}
