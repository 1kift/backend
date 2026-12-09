package io.github.kift.domain.payment.entity;

public enum PaymentStatus {
    READY, PAID,
    FAILED,   // 결제창에서 취소해 버린 결제. 다시 결제하면 새 결제를 만든다
    CANCELLED // 결제됐지만 쿠폰을 줄 수 없어 PortOne에서 환불한 결제 (주문 만료 뒤 결제, 금액 불일치)
}