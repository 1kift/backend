package io.github.kift.domain.order.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name="orders")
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
    private Long productId;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private int totalPrice;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(20)",nullable = false)
    private OrderStatus status = OrderStatus.PENDING;

    @Column(nullable = false)
    private LocalDateTime expiredAt;

    public static OrderEntity pending(
            String orderNo, Long userId, Long eventId, Long productId,
            int quantity, int totalPrice, LocalDateTime expiredAt) {
        OrderEntity order = new OrderEntity();
        order.orderNo = orderNo;
        order.userId = userId;
        order.eventId = eventId;
        order.productId = productId;
        order.quantity = quantity;
        order.totalPrice = totalPrice;
        order.expiredAt = expiredAt;
        return order;
    }

    public void markPaid() {
        this.status = OrderStatus.PAID;
    }
}
