package io.github.kift.domain.payment.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name="`payment`")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class PaymentEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique =true, columnDefinition = "VARCHAR(255)", nullable = false)
    private String paymentId;

    @Column(columnDefinition = "VARCHAR(255)")
    private String transactionId;

    @Column(nullable = false)
    private Long orderId;

    @Column(nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(20)", nullable = false)
    private PaymentStatus paymentStatus;

    @Column(nullable = false)
    private int amount;

    @Column(columnDefinition = "VARCHAR(20)", nullable = false)
    private String payMethod;

    @Column(columnDefinition = "VARCHAR(255)")
    private String errorMessage;

    private String webhookStoreId;

    private Instant webhookOccurredAt;

    public static PaymentEntity ready(String paymentId, Long orderId, Long userId, int amount) {
        PaymentEntity payment = new PaymentEntity();
        payment.paymentId = paymentId;
        payment.orderId = orderId;
        payment.userId = userId;
        payment.amount = amount;
        payment.payMethod = "CARD";
        payment.paymentStatus = PaymentStatus.READY;
        return payment;
    }

    public boolean recordPaidWebhook(String transactionId, String storeId, Instant occurredAt) {
        if (this.transactionId != null && !this.transactionId.equals(transactionId)) {
            return false;
        }
        if (this.webhookStoreId != null && !this.webhookStoreId.equals(storeId)) {
            return false;
        }

        this.transactionId = transactionId;
        this.webhookStoreId = storeId;

        if (this.webhookOccurredAt == null) {
            this.webhookOccurredAt = occurredAt;
        }
        return true;
    }

    // PortOne 결제 조회로 금액을 확인한 뒤에만 부른다 (PaymentService.sync).
    public void markPaid(String transactionId) {
        this.paymentStatus = PaymentStatus.PAID;
        this.transactionId = transactionId;
    }

    // PortOne에서 환불(결제 취소)이 끝난 뒤에만 부른다 (PaymentService.sync).
    public void markCancelled(String transactionId, String reason) {
        this.paymentStatus = PaymentStatus.CANCELLED;
        this.transactionId = transactionId;
        this.errorMessage = reason;
    }

    // PortOne 조회로 결제 실패 또는 미결제를 확인한 뒤에만 부른다.
    public void markFailed(String reason) {
        this.paymentStatus = PaymentStatus.FAILED;
        this.errorMessage = reason.length() > 255 ? reason.substring(0,255) : reason ;
    }
}
