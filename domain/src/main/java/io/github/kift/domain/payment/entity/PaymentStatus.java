package io.github.kift.domain.payment.entity;

public enum PaymentStatus {
    READY, PAID,
    FAILED, // 결제창에서 취소했거나 결제에 실패한 결제 (포트원 Failed)
    CANCELLED // 결제됐지만 쿠폰을 줄 수 없어 PortOne에서 환불한 결제 (주문 만료 뒤 결제, 금액 불일치), 또는 포트원에서 직접 취소한 결제
}