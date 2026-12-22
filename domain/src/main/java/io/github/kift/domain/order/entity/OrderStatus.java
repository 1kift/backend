package io.github.kift.domain.order.entity;

/**
 * 주문 상태.
 *
 * <p>active: 이 상태의 주문이 "유효한 주문"으로 이벤트 참여 자리를 차지하는지.
 * true면 같은 계정은 같은 이벤트에 다시 주문할 수 없다 (OrderEntity.activeEventId, docs/order/one-order-per-user.md).
 * 상태를 추가할 때 생성자 인자로 반드시 정해야 하므로, 정하는 것을 빠뜨릴 수 없다.
 * 예: 취소·환불처럼 다시 주문할 수 있어야 하는 상태는 false.
 */
public enum OrderStatus {
    PENDING(true),   // 결제 대기: 재고를 선점했다
    PAID(true),      // 결제 완료
    EXPIRED(false);  // 결제 없이 만료: 재고를 돌려줬고 다시 주문할 수 있다

    private final boolean active;

    OrderStatus(boolean active) {
        this.active = active;
    }

    public boolean isActive() {
        return active;
    }
}
