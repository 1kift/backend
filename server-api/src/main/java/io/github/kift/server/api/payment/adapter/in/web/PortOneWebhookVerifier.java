package io.github.kift.server.api.payment.adapter.in.web;

import io.portone.sdk.server.errors.WebhookVerificationException;
import io.portone.sdk.server.webhook.Webhook;
import io.portone.sdk.server.webhook.WebhookVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class PortOneWebhookVerifier {

    private final WebhookVerifier verifier;

    public PortOneWebhookVerifier(@Value("${portone.webhook-secret}") String secret) {
        this.verifier = new WebhookVerifier(secret);
    }

    public Webhook verify(String rawBody, HttpHeaders headers) throws WebhookVerificationException {
        try {
            return verifier.verify(
                    rawBody,
                    headers.getFirst(WebhookVerifier.HEADER_ID),
                    headers.getFirst(WebhookVerifier.HEADER_SIGNATURE),
                    headers.getFirst(WebhookVerifier.HEADER_TIMESTAMP)
            );
        } catch (WebhookVerificationException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "포트원 웹훅 서명 검증에 실패했습니다.",e);
        }
    }
}
