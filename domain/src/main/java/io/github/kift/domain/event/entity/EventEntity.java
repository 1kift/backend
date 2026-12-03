package io.github.kift.domain.event.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "event")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class EventEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, columnDefinition = "CHAR(36)", nullable = false)
    private String eventId;

    @Column(nullable = false)
    private Long productId;

    @Column(nullable = false)
    private int price;

    @Column(nullable = false)
    private int totalStock;

    @Column(nullable = false)
    private int remainingStock;

    @Column(nullable = false)
    private LocalDateTime openAt;

    @Column(nullable = false)
    private LocalDateTime closeAt;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(20)", nullable = false)
    private EventStatus status;

    public static EventEntity create(Long productId, int price, int stock,
                                     LocalDateTime openAt, LocalDateTime closeAt) {
        EventEntity event = new EventEntity();
        event.eventId = UUID.randomUUID().toString();
        event.productId = productId;
        event.price = price;
        event.totalStock = stock;
        event.remainingStock = stock;
        event.openAt = openAt;
        event.closeAt = closeAt;
        event.status = EventStatus.OPEN;
        return event;
    }

    // 시작 전에만 수정할 수 있다. 시작 전에는 팔린 수량이 없으므로 남은 재고도 새 재고로 맞춘다.
    public void update(Long productId, int price, int stock,
                       LocalDateTime openAt, LocalDateTime closeAt) {
        this.productId = productId;
        this.price = price;
        this.totalStock = stock;
        this.remainingStock = stock;
        this.openAt = openAt;
        this.closeAt = closeAt;
    }

    public boolean isStarted(LocalDateTime now) {
        return !now.isBefore(openAt);
    }
}
