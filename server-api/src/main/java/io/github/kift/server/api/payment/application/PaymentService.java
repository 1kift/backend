package io.github.kift.server.api.payment.application;

import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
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
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService implements PaymentUseCase {

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final PaymentGateway paymentGateway;
    private final EventRepository eventRepository;
    private final ProductRepository productRepository;

    private static final String DEFAULT_ORDER_NAME = "1K Gift 쿠폰";
    private static final int UNFINISHED_BATCH_SIZE = 100;
    // 주문이 만료돼도 결제창은 열려 있을 수 있어, 늦게 결제하는 사람까지 확인하도록 기다린다.
    private static final long UNFINISHED_WAIT_MINUTES = 10;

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

        PaymentEntity payment = paymentRepository.findByOrderIdAndPaymentStatus(order.getId(), PaymentStatus.READY)
                .orElseGet(() -> {
                    String paymentId = UUID.randomUUID().toString();
                    PaymentEntity ready = PaymentEntity.ready(
                            paymentId, order.getId(), userId, order.getTotalPrice()
                    );
                    return paymentRepository.save(ready);
                });

        return new PreparedPayment(
                payment.getPaymentId(),
                orderName(order),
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

    // 결제창에 보일 주문명 = 상품명 (삭제된 상품도 이름은 그대로 쓴다). 수량은 항상 1이라 붙이지 않는다.
    // 이벤트나 상품을 찾지 못하면 기본 이름을 쓴다. 표시용 이름 때문에 결제를 막지 않는다.
    private String orderName(OrderEntity order) {
        return eventRepository.findById(order.getEventId())
                .flatMap(event -> productRepository.findById(event.getProductId()))
                .map(ProductEntity::getName)
                .orElseGet(() -> {
                    log.warn("결제 준비: 상품명을 찾지 못해 기본 주문명 사용 orderNo={}, eventId={}",
                            order.getOrderNo(), order.getEventId());
                    return DEFAULT_ORDER_NAME;
                });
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

        sync(payment, false);
    }

    /** 포트원 콘솔이나 PG에서 취소한 결제를 반영한다. 우리가 환불한 결제는 이미 CANCELLED라 아무것도 하지 않는다. */
    @Override
    @Transactional
    public void receiveCancelledWebhook(String paymentId, String storeId) {
        if (!this.storeId.equals(storeId)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "웹훅의 상점 ID가 일치하지 않습니다.");

        PaymentEntity payment = paymentRepository.findByPaymentId(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "준비된 결제를 찾을 수 없습니다."));

        if (payment.getPaymentStatus() == PaymentStatus.CANCELLED) return;

        // 2xx가 아니면 포트원이 웹훅을 다시 보낸다.
        if (!(paymentGateway.getPayment(paymentId) instanceof GatewayPayment.Cancelled cancelled)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "포트원에서 취소되지 않은 결제입니다.");
        }

        if (payment.getPaymentStatus() == PaymentStatus.PAID) {
            log.warn("결제 완료 후 포트원에서 취소됨. 주문은 PAID로 남는다 paymentId={} orderId={}", paymentId, payment.getOrderId());
        }
        payment.markCancelled(cancelled.transactionId(), "포트원에서 취소된 결제");
    }

    /** 결제 결과 확인. localhost에는 웹훅이 오지 않으므로 결제창이 끝난 뒤 이 API로도 확인한다. */
    @Override
    @Transactional
    public PaymentResult complete(String paymentId, Long userId, boolean pgError) {
        PaymentEntity payment = paymentRepository.findByPaymentId(paymentId)
                .filter(p -> p.getUserId().equals(userId))   // 남의 결제는 없는 것처럼 404
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "결제를 찾을 수 없습니다."));

        sync(payment, pgError);

        String orderNo = orderRepository.findById(payment.getOrderId()).orElseThrow().getOrderNo();
        return new PaymentResult(paymentId, orderNo, payment.getPaymentStatus());
    }

    @Override
    public List<String> findUnfinishedPaymentIds(String afterPaymentId) {
        LocalDateTime before = LocalDateTime.now().minusMinutes(UNFINISHED_WAIT_MINUTES);
        return paymentRepository.findUnfinishedPaymentIds(before, afterPaymentId, Limit.of(UNFINISHED_BATCH_SIZE));
    }

    /** 돈을 냈으면 환불하고, 내지 않은 것이 확실할 때만 FAILED로 끝낸다. FAILED가 되면 스케줄러가 다시 확인하지 않는다. */
    @Override
    @Transactional
    public void closeUnfinished(String paymentId) {
        PaymentEntity payment = paymentRepository.findByPaymentId(paymentId).orElseThrow();
        if (payment.getPaymentStatus() != PaymentStatus.READY) return;   // 찾은 뒤 웹훅이나 결제 확인 API가 먼저 끝냄

        GatewayPayment actual = paymentGateway.getPayment(paymentId);
        if (actual instanceof GatewayPayment.NotPaid) {
            payment.markFailed("결제 기한 만료");
            return;
        }
        if (actual instanceof GatewayPayment.Unsettled unsettled) {
            log.warn("아직 끝나지 않은 결제라 READY로 두고 다시 확인 paymentId={} status={}", paymentId, unsettled.status());
            return;
        }
        apply(payment, actual);
    }

    /**
     * PortOne에 결제를 조회해 우리 DB에 반영한다. 웹훅과 결제 확인 API가 같이 쓰고, 여러 번 불려도 결과가 같다.
     * 브라우저가 보낸 금액은 바꿀 수 있으므로 웹훅만 믿지 않고 PortOne 조회 결과로 확인한다.
     * 돈을 받았으면 쿠폰을 주거나(PAID) 환불한다(CANCELLED). 돈만 받고 둘 다 안 하는 경우는 없어야 한다.
     */
    private void sync(PaymentEntity payment, boolean pgError) {
        PaymentStatus status = payment.getPaymentStatus();

        if (status != PaymentStatus.READY && status != PaymentStatus.FAILED) return;   // 이미 끝난 결제

        GatewayPayment actual = paymentGateway.getPayment(payment.getPaymentId());
        // 결제창을 닫아도 주문은 유지한다. 승인 대기 중에는 새 결제 번호를 발급하지 않는다.
        if (pgError && status == PaymentStatus.READY && actual instanceof GatewayPayment.NotPaid) {
            payment.markFailed("결제창 PG 오류로 미결제");
            return;
        }
        apply(payment, actual);
    }

    /** 조회 결과를 READY나 FAILED인 결제에 반영한다. */
    private void apply(PaymentEntity payment, GatewayPayment actual) {
        // 환불은 됐는데 DB 반영 전에 실패했거나, 콘솔에서 직접 취소한 결제
        if (actual instanceof GatewayPayment.Cancelled cancelled) {
            payment.markCancelled(cancelled.transactionId(), "포트원에서 취소된 결제");
            return;
        }
        if(actual instanceof GatewayPayment.Failed failed) {
            if (payment.getPaymentStatus() == PaymentStatus.READY) payment.markFailed(failed.reason());
            return;
        }

        if (!(actual instanceof GatewayPayment.Paid paid)) return;   // 아직 결제 전

        if (paid.amount() != payment.getAmount()
                || !"KRW".equals(paid.currency())
                || !storeId.equals(paid.storeId())) {
            log.error("결제 검증 실패 paymentId={} 기대금액={} 실제금액={}",
                    payment.getPaymentId(), payment.getAmount(), paid.amount());
            refund(payment, paid, "결제 금액이 주문과 달라 자동 환불");
            return;
        }

        // 만료 스케줄러와 같은 주문을 동시에 바꾸지 않게 주문 row를 잠근다. 먼저 잡은 쪽이 이긴다.
        OrderEntity order = orderRepository.findForUpdateById(payment.getOrderId()).orElseThrow();
        // 스케줄러가 먼저 만료시킨 주문: 재고가 이미 돌아갔으므로 쿠폰을 줄 수 없다. 주문 상태는 그대로 둔다.
        if (order.getStatus() != OrderStatus.PENDING) {
            refund(payment, paid, "주문이 만료되어 자동 환불");
            return;
        }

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
     */
    private void refund(PaymentEntity payment, GatewayPayment.Paid paid, String reason) {
        paymentGateway.refund(payment.getPaymentId(), reason);
        log.warn("자동 환불 완료 paymentId={} reason={} paidAt={}", payment.getPaymentId(), reason, paid.paidAt());
        payment.markCancelled(paid.transactionId(), reason);
    }
}
