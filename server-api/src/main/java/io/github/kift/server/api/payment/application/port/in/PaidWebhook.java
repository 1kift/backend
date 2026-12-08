package io.github.kift.server.api.payment.application.port.in;

import java.time.Instant;

/** 서명 검증이 끝난 결제 완료 웹훅 */
public record PaidWebhook(
        String paymentId,
        String transactionId,
        String storeId,
        Instant occurredAt
) {
}
