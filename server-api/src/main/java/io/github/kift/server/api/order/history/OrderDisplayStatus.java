package io.github.kift.server.api.order.history;

// 주문 내역 화면에 보여 줄 상태. 주문 상태 + 만료 시각 + 결제 상태로 계산한다 (OrderHistoryView).
public enum OrderDisplayStatus {
    PAID,             // 결제 완료
    AWAITING_PAYMENT, // 결제 대기: 만료 전이라 결제하기 버튼을 보여 준다
    EXPIRED,          // 결제 없이 기한이 지남
    REFUNDED          // 결제됐지만 자동 환불됨 (만료 뒤 결제, 금액 불일치 등)
}
