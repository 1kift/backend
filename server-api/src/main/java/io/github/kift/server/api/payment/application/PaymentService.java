package io.github.kift.server.api.payment.application;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.payment.application.port.in.PaidWebhook;
import io.github.kift.server.api.payment.application.port.in.PaymentResult;
import io.github.kift.server.api.payment.application.port.in.PaymentUseCase;
import io.github.kift.server.api.payment.application.port.in.PreparedPayment;
import io.github.kift.server.api.payment.application.port.out.GatewayPayment;
import io.github.kift.server.api.payment.application.port.out.PaymentGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService implements PaymentUseCase {

    private final int COUPON_PRICE = 1000;

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final PaymentGateway paymentGateway;

    @Value("${portone.store-id}")
    private String storeId;

    @Value("${portone.channel-key}")
    private String channelKey;

    @Override
    @Transactional
    public PreparedPayment prepare(String orderNo, Long userId) {
        OrderEntity order = orderRepository.findLockedByOrderNoAndUserId(orderNo, userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "주문을 찾을 수 없습니다."));

        if(order.getStatus() != OrderStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "결제 대기 상태의 주문만 결제할 수 있습니다.");
        }

        if(!order.getExpiredAt().isAfter(LocalDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "만료된 주문입니다.");
        }

        UserEntity buyer = userRepository.findByIdAndDeletedFalse(order.getUserId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"구매자 정보를 찾을 수 없습니다."));

        // 결제창에서 취소하고 다시 누른 경우: 이전 결제를 FAILED로 바꾸고 새 결제를 만든다.
        // "취소했다"는 건 브라우저 말이라서, 포트원에 물어보고 정말 결제가 안 된 것만 바꾼다.
        paymentRepository.findByOrderIdAndPaymentStatus(order.getId(), PaymentStatus.READY)
                .ifPresent(previous -> {
                    if (paymentGateway.getPayment(previous.getPaymentId()) instanceof GatewayPayment.Paid) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "이전 결제가 완료되어 확인 중입니다.");
                    }
                    previous.markFailed("결제창에서 취소하고 다시 결제");
                });

        PaymentEntity payment = paymentRepository.save(PaymentEntity.ready(
                UUID.randomUUID().toString(), order.getId(), userId, order.getTotalPrice()));

        return new PreparedPayment(
                payment.getPaymentId(),
                "1K Gift 쿠폰 1장",
                payment.getAmount(),
                "KRW",
                payment.getPayMethod(),
                storeId,
                channelKey,
                buyer.getName(),
                buyer.getPhone(),
                buyer.getEmail()
        );
    }

    /** 결제 완료 웹훅 처리. 서명 검증은 PaymentController에서 끝났다. */
    @Override
    @Transactional
    public void receiveWebhook(PaidWebhook webhook) {
        if (!storeId.equals(webhook.storeId())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "웹훅의 상점 ID가 일치하지 않습니다.");

        PaymentEntity payment = paymentRepository.findByPaymentId(webhook.paymentId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "준비된 결제를 찾을 수 없습니다."));

        boolean recorded = payment.recordPaidWebhook(webhook.transactionId(), webhook.storeId(), webhook.occurredAt());

        if (!recorded) throw new ResponseStatusException(HttpStatus.CONFLICT, "이 결제에는 다른 거래가 이미 기록되어 있습니다.");

        sync(payment);
    }

    /** 결제 결과 확인. localhost에는 웹훅이 오지 않으므로 결제창이 끝난 뒤 이 API로도 확인한다. */
    @Override
    @Transactional
    public PaymentResult complete(String paymentId, Long userId) {
        PaymentEntity payment = paymentRepository.findByPaymentId(paymentId)
                .filter(p -> p.getUserId().equals(userId))   // 남의 결제는 없는 것처럼 404
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "결제를 찾을 수 없습니다."));

        sync(payment);

        String orderNo = orderRepository.findById(payment.getOrderId()).orElseThrow().getOrderNo();
        return new PaymentResult(paymentId, orderNo, payment.getPaymentStatus());
    }

    /**
     * PortOne에 결제를 조회해 우리 DB에 반영한다. 웹훅과 결제 확인 API가 같이 쓰고, 여러 번 불려도 결과가 같다.
     * 브라우저가 보낸 금액은 바꿀 수 있으므로 웹훅만 믿지 않고 PortOne 조회 결과로 확인한다.
     * 돈을 받았으면 쿠폰을 주거나(PAID) 환불한다(CANCELLED). 돈만 받고 둘 다 안 하는 경우는 없어야 한다.
     */
    private void sync(PaymentEntity payment) {
        PaymentStatus status = payment.getPaymentStatus();
        if (status != PaymentStatus.READY && status != PaymentStatus.FAILED) return;   // 이미 끝난 결제

        GatewayPayment actual = paymentGateway.getPayment(payment.getPaymentId());

        // 환불은 됐는데 DB 반영 전에 실패했거나, 콘솔에서 직접 취소한 결제
        if (actual instanceof GatewayPayment.Cancelled cancelled) {
            payment.markCancelled(cancelled.transactionId(), "포트원에서 취소된 결제");
            return;
        }
        if (!(actual instanceof GatewayPayment.Paid paid)) return;   // 아직 결제 전

        // 버린 결제가 결제됐다 (결제창을 두 개 열었거나 결제하기를 두 번 눌렀다). 쿠폰은 새 결제로 주므로 환불한다.
        if (status == PaymentStatus.FAILED) {
            refund(payment, paid, "다시 결제해서 버린 결제라 자동 환불");
            return;
        }

        if (paid.amount() != payment.getAmount()
                || !"KRW".equals(paid.currency())
                || !storeId.equals(paid.storeId())) {
            log.error("결제 검증 실패 paymentId={} 기대금액={} 실제금액={}",
                    payment.getPaymentId(), payment.getAmount(), paid.amount());
            refund(payment, paid, "결제 금액이 주문과 달라 자동 환불");
            return;
        }

        OrderEntity order = orderRepository.findById(payment.getOrderId()).orElseThrow();
        Instant expiredAt = order.getExpiredAt().atZone(ZoneId.systemDefault()).toInstant();
        if (paid.paidAt().isAfter(expiredAt)) {
            refund(payment, paid, "결제 시간이 지나 자동 환불");
            return;
        }

        payment.markPaid(paid.transactionId());
        order.markPaid();
    }

    /**
     * 쿠폰을 줄 수 없는 결제를 PortOne에서 전액 환불한다.
     * 환불에 실패하면 예외를 던져 READY로 남긴다: 웹훅 재전송이나 결제 확인을 다시 부를 때 다시 시도된다.
     */
    private void refund(PaymentEntity payment, GatewayPayment.Paid paid, String reason) {
        paymentGateway.refund(payment.getPaymentId(), reason);
        log.warn("자동 환불 완료 paymentId={} reason={} paidAt={}", payment.getPaymentId(), reason, paid.paidAt());
        payment.markCancelled(paid.transactionId(), reason);
    }
}
