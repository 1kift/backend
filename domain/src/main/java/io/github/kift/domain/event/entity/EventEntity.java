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

    /**
     * 재고 낙관적 락(OptimisticLockStockReserver) 전용 버전.
     * JPA @Version이 아니다. @Version을 붙이면 모든 dirty checking UPDATE에 버전 검사가 들어가서
     * 다른 재고 선점 방식(0·1단계 재현 등)의 동작까지 바뀌기 때문에, 버전 검사 UPDATE 쿼리로만 다룬다.
     */
    @Column(nullable = false)
    private long stockVersion;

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

    // 지금 구매할 수 있는 이벤트인지 (openAt <= now < closeAt, OPEN 상태)
    public boolean isOpen(LocalDateTime now) {
        return status == EventStatus.OPEN && isStarted(now) && now.isBefore(closeAt);
    }

    public boolean hasStock(int quantity) {
        return remainingStock >= quantity;
    }

    // 재고가 음수가 되지 않게 막는 최소한의 보호. 동시성까지 막아 주지는 않는다.
    public void decreaseStock(int quantity) {
        if (!hasStock(quantity)) {
            throw new IllegalStateException("남은 재고(" + remainingStock + ")보다 많이 차감할 수 없습니다: " + quantity);
        }
        this.remainingStock -= quantity;
    }
}
