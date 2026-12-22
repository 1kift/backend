package io.github.kift.server.api.payment.adapter.in.web;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.payment.adapter.in.web.dto.CompletePaymentRequest;
import io.github.kift.server.api.payment.adapter.in.web.dto.CompletePaymentResponse;
import io.github.kift.server.api.payment.adapter.in.web.dto.PreparePaymentRequest;
import io.github.kift.server.api.payment.adapter.in.web.dto.PreparePaymentResponse;
import io.github.kift.server.api.payment.application.port.in.PaidWebhook;
import io.github.kift.server.api.payment.application.port.in.PaymentUseCase;
import io.portone.sdk.server.errors.WebhookVerificationException;
import io.portone.sdk.server.webhook.Webhook;
import io.portone.sdk.server.webhook.WebhookTransactionCancelledCancelled;
import io.portone.sdk.server.webhook.WebhookTransactionPaid;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/payments") //POST www.google.com/api/v1/payments HTTP METHOD
@RequiredArgsConstructor
@Slf4j
public class PaymentController {

    private final PaymentUseCase paymentUseCase;
    private final PortOneWebhookVerifier webhookVerifier;

    @PostMapping
    public ApiResponse<PreparePaymentResponse> prepare(
            @Valid @RequestBody PreparePaymentRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
            ) {
        return ApiResponse.ok(PreparePaymentResponse.from(
                paymentUseCase.prepare(request.orderNo(), principal.getUser().getId())));
    }

    @PostMapping("/complete")
    public ApiResponse<CompletePaymentResponse> complete(
            @Valid @RequestBody CompletePaymentRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
    ) {
        return ApiResponse.ok(CompletePaymentResponse.from(
                paymentUseCase.complete(request.paymentId(), principal.getUser().getId(), request.hasPgError())));
    }

    /** PortOne은 응답의 상태 코드(2xx인지)만 보고 본문은 읽지 않는다. */
    @PostMapping("/webhook")
    public ApiResponse<Void> receiveWebhook(
            @RequestBody String rawBody,
            @RequestHeader HttpHeaders headers
    ) throws WebhookVerificationException {
        Webhook event = webhookVerifier.verify(rawBody, headers);

        if (event instanceof WebhookTransactionPaid paid) {
            var data = paid.getData();
            paymentUseCase.receiveWebhook(new PaidWebhook(
                    data.getPaymentId(), data.getTransactionId(), data.getStoreId(), paid.getTimestamp()
            ));
        } else if (event instanceof WebhookTransactionCancelledCancelled cancelled) {   // 전액 취소
            var data = cancelled.getData();
            paymentUseCase.receiveCancelledWebhook(data.getPaymentId(), data.getStoreId());
        }
        return ApiResponse.ok();
    }
}
