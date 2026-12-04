package io.github.kift.server.api.payment.service;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.payment.dto.CompletePaymentResponse;
import io.github.kift.server.api.payment.dto.PaidPaymentWebhookDto;
import io.github.kift.server.api.payment.dto.PaymentBuyerResponse;
import io.github.kift.server.api.payment.dto.PreparePaymentResponse;
import io.github.kift.server.api.payment.portone.PortOneWebhookVerifier;
import io.portone.sdk.server.errors.PaymentNotFoundException;
import io.portone.sdk.server.errors.WebhookVerificationException;
import io.portone.sdk.server.payment.PaidPayment;
import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.webhook.Webhook;
import io.portone.sdk.server.webhook.WebhookTransactionPaid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService {

    private final int COUPON_PRICE = 1000;

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final PortOneWebhookVerifier webhookVerifier;
    private final UserRepository userRepository;
    private final PaymentClient portOne;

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

        UserEntity buyer = userRepository.findByIdAndDeletedFalse(order.getUserId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"구매자 정보를 찾을 수 없습니다."));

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
                channelKey,
                PaymentBuyerResponse.from(buyer)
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

        sync(payment);

        return Optional.of(new PaidPaymentWebhookDto(
                payment.getPaymentId(),
                payment.getTransactionId(),
                payment.getWebhookStoreId(),
                payment.getWebhookOccurredAt()
        ));
    }

    /** 결제 결과 확인. localhost에는 웹훅이 오지 않으므로 결제창이 끝난 뒤 이 API로도 확인한다. */
    @Transactional
    public CompletePaymentResponse complete(String paymentId, Long userId) {
        PaymentEntity payment = paymentRepository.findByPaymentId(paymentId)
                .filter(p -> p.getUserId().equals(userId))   // 남의 결제는 없는 것처럼 404
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "결제를 찾을 수 없습니다."));

        sync(payment);

        String orderNo = orderRepository.findById(payment.getOrderId()).orElseThrow().getOrderNo();
        return new CompletePaymentResponse(paymentId, orderNo, payment.getPaymentStatus());
    }

    /**
     * PortOne에 결제를 조회해 금액·통화·상점이 맞으면 결제와 주문을 PAID로 바꾼다.
     * 웹훅과 결제 확인 API가 같이 쓰고, 여러 번 불려도 결과가 같다.
     * 브라우저가 보낸 금액은 바꿀 수 있으므로 웹훅만 믿지 않고 PortOne 조회 결과로 확인한다.
     */
    private void sync(PaymentEntity payment) {
        if (payment.getPaymentStatus() == PaymentStatus.PAID) return;

        io.portone.sdk.server.payment.Payment actual;
        try {
            actual = portOne.getPayment(payment.getPaymentId()).join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof PaymentNotFoundException) return;   // 결제창을 닫아 PortOne에 기록이 없음
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "포트원 결제 조회에 실패했습니다.", e);
        }
        if (!(actual instanceof PaidPayment paid)) return;   // 아직 결제 전

        if (paid.getAmount().getTotal() != payment.getAmount()
                || !"KRW".equals(paid.getCurrency().getValue())
                || !storeId.equals(paid.getStoreId())) {
            log.error("결제 검증 실패 paymentId={} 기대금액={} 실제금액={}",
                    payment.getPaymentId(), payment.getAmount(), paid.getAmount().getTotal());
            throw new ResponseStatusException(HttpStatus.CONFLICT, "결제 금액이 주문과 다릅니다.");
        }

        // TODO: 주문 만료(1분) 뒤에 결제된 경우의 정책 (받을지, 환불할지)
        payment.markPaid(paid.getTransactionId());
        orderRepository.findById(payment.getOrderId()).orElseThrow().markPaid();
    }
}
