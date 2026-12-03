package io.github.kift.server.api.payment.dto;

import io.portone.sdk.server.webhook.WebhookTransactionPaid;

import java.time.Instant;

public record PaidPaymentWebhookDto(
        String paymentId,
        String transactionId,
        String storeId,
        Instant occurredAt
) {
    public static PaidPaymentWebhookDto from(WebhookTransactionPaid event) {
        var data = event.getData();
        return new PaidPaymentWebhookDto(
                data.getPaymentId(),
                data.getTransactionId(),
                data.getStoreId(),
                event.getTimestamp()
        );
    }
}