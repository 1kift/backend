package io.github.kift.domain.order.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "orders", indexes = {
        @Index(name = "idx_orders_status_expired_at", columnList = "status, expired_at"),
        @Index(name = "idx_orders_user_created", columnList = "user_id, created_at"),
        @Index(name = "idx_orders_event_status", columnList = "event_id, status")
}, uniqueConstraints = {
        // 계정 하나는 이벤트 하나에 유효한 주문을 1건만 갖는다 (docs/order/one-order-per-user.md)
        @UniqueConstraint(name = OrderEntity.UK_USER_ACTIVE_EVENT, columnNames = {"user_id", "active_event_id"})
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderEntity extends BaseEntity {

    // 중복 주문 예외를 다른 무결성 오류와 구분할 때 이 이름으로 확인한다 (OrderService).
    public static final String UK_USER_ACTIVE_EVENT = "uk_orders_user_active_event";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String orderNo;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long eventId;

    // 유효한 주문(status.isActive())이면 eventId와 같고, 아니면 null이다.
    // 유니크 제약은 null끼리 중복으로 보지 않으므로 만료된 뒤에는 다시 주문할 수 있다.
    // status에서 계산되는 값이라 직접 바꾸지 않는다. 상태는 changeStatus로만 바꾼다.
    @Column(nullable = true)
    private Long activeEventId;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private int totalPrice;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(20)",nullable = false)
    private OrderStatus status;

    @Column(nullable = false)
    private LocalDateTime expiredAt;

    public static OrderEntity pending(Long userId, Long eventId, int quantity, int totalPrice, LocalDateTime expiredAt) {
        OrderEntity order = new OrderEntity();
        order.orderNo = UUID.randomUUID().toString();
        order.userId = userId;
        order.eventId = eventId;
        order.quantity = quantity;
        order.totalPrice = totalPrice;
        order.expiredAt = expiredAt;
        order.changeStatus(OrderStatus.PENDING);
        return order;
    }

    public void markPaid() {
        requirePending("결제 완료");
        changeStatus(OrderStatus.PAID);
    }

    // 결제하지 않은 채 만료 시각이 지난 주문. 재고 복구는 호출한 쪽(만료 스케줄러)이 한다.
    public void expire() {
        requirePending("만료");
        changeStatus(OrderStatus.EXPIRED);
    }

    /**
     * 상태를 바꾸는 유일한 곳. activeEventId를 상태에 맞춰 같이 바꾼다.
     * 상태마다 activeEventId를 따로 챙기면, 새 상태(취소, 환불 등)를 추가할 때 빠뜨려
     * 그 계정이 그 이벤트에 영원히 다시 주문하지 못하게 될 수 있다.
     */
    private void changeStatus(OrderStatus next) {
        this.status = next;
        this.activeEventId = next.isActive() ? eventId : null;
    }

    private void requirePending(String action) {
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateException(status + " 주문은 " + action + " 처리할 수 없습니다: " + orderNo);
        }
    }
}
