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
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String orderNo;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long eventId;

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
        order.status = OrderStatus.PENDING;
        order.expiredAt = expiredAt;
        return order;
    }

    public void markPaid() {
        requirePending("결제 완료");
        this.status = OrderStatus.PAID;
    }

    // 결제하지 않은 채 만료 시각이 지난 주문. 재고 복구는 호출한 쪽(만료 스케줄러)이 한다.
    public void expire() {
        requirePending("만료");
        this.status = OrderStatus.EXPIRED;
    }

    private void requirePending(String action) {
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateException(status + " 주문은 " + action + " 처리할 수 없습니다: " + orderNo);
        }
    }
}
