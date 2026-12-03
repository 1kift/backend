package io.github.kift.server.api.payment.service;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.server.api.payment.dto.PaidPaymentWebhookDto;
import io.github.kift.server.api.payment.dto.PreparePaymentResponse;
import io.github.kift.server.api.payment.portone.PortOneWebhookVerifier;
import io.portone.sdk.server.errors.WebhookVerificationException;
import io.portone.sdk.server.webhook.Webhook;
import io.portone.sdk.server.webhook.WebhookTransactionPaid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService {

    private final int COUPON_PRICE = 1000;

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final PortOneWebhookVerifier webhookVerifier;

    @Value("${portone.store-id}")
    private String storeId;

    @Value("${portone.channel-key}")
    private String channelKey;

    @Transactional
    public PreparePaymentResponse prepare(String orderNo, Long userId) {
        OrderEntity order = orderRepository.findLockedByOrderNoAndUserId(orderNo, userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "주문을 찾을 수 없습니다."));

        if(order.getStatus() != OrderStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "결제 대기 상태의 주문만 결제할 수 있습니다.");
        }

        if(!order.getExpiredAt().isAfter(LocalDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "쿠폰 1장의 결제 금액은 1,000원입니다.");
        }

        PaymentEntity payment = paymentRepository.findByOrderId(order.getId())
                .orElseGet(() -> {
                    String paymentId = UUID.randomUUID().toString();
                    PaymentEntity ready = PaymentEntity.ready(
                            paymentId, order.getId(), userId, order.getTotalPrice()
                    );
                    return paymentRepository.save(ready);
                });

        if (payment.getPaymentStatus() != PaymentStatus.READY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"이미 완료되었거나 실패한 결제입니다.");
        }

        return new PreparePaymentResponse(
                payment.getPaymentId(),
                "1K Gift 쿠폰 1장",
                payment.getAmount(),
                "KRW",
                payment.getPayMethod(),
                storeId,
                channelKey
        );
    }

    @Transactional
    public Optional<PaidPaymentWebhookDto> receiveWebhook(
            String rawBody,
            HttpHeaders headers
    ) throws WebhookVerificationException {
        Webhook event = webhookVerifier.verify(rawBody, headers);

        if (!(event instanceof WebhookTransactionPaid paid)) return Optional.empty();

        PaidPaymentWebhookDto dto = PaidPaymentWebhookDto.from(paid);

        if (!storeId.equals(dto.storeId())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "웹훅의 상점 ID가 일치하지 않습니다.");

        PaymentEntity payment = paymentRepository.findByPaymentId(dto.paymentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "준비된 결제를 찾을 수 없습니다."));

        boolean recorded = payment.recordPaidWebhook(dto.transactionId(), dto.storeId(), dto.occurredAt());

        if (!recorded) throw new ResponseStatusException(HttpStatus.CONFLICT, "이 결제에는 다른 거래가 이미 기록되어 있습니다.");

        return Optional.of(new PaidPaymentWebhookDto(
                payment.getPaymentId(),
                payment.getTransactionId(),
                payment.getWebhookStoreId(),
                payment.getWebhookOccurredAt()
        ));
    }
}
