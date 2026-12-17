package io.github.kift.domain.event.repository;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.entity.EventStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface EventRepository extends JpaRepository<EventEntity, Long> {

    Optional<EventEntity> findByEventId(String eventId);

    // 지금 진행 중인 이벤트 (openAt <= now < closeAt) 중 가장 먼저 시작한 것
    Optional<EventEntity> findFirstByStatusAndOpenAtLessThanEqualAndCloseAtAfterOrderByOpenAtAsc(
            EventStatus status, LocalDateTime openAtBound, LocalDateTime closeAtBound);

    // 아직 시작 전인 이벤트 (now < openAt) 중 가장 빨리 시작하는 것
    Optional<EventEntity> findFirstByStatusAndOpenAtAfterOrderByOpenAtAsc(EventStatus status, LocalDateTime now);

    // 이벤트 수정/삭제 시 같은 이벤트를 동시에 바꾸지 못하게 row 락을 건다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM EventEntity e WHERE e.eventId = :eventId")
    Optional<EventEntity> findForUpdateByEventId(@Param("eventId") String eventId);

    // 주문 만료 처리가 주문을 바꾸기 전에 이벤트 row부터 잠글 때 쓴다 (락 순서를 주문 생성과 맞춘다).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM EventEntity e WHERE e.id = :id")
    Optional<EventEntity> findForUpdateById(@Param("id") Long id);

    /**
     * 낙관적 락: 읽었을 때의 버전이 그대로일 때만 계산한 재고 값을 쓴다 (compare-and-set).
     * 반환값이 0이면 그 사이에 다른 트랜잭션이 재고를 바꾼 것이다.
     */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE EventEntity e
               SET e.remainingStock = :newStock, e.stockVersion = :version + 1
             WHERE e.id = :id AND e.stockVersion = :version
            """)
    int updateStockIfVersionMatches(@Param("id") Long id,
                                    @Param("version") long version,
                                    @Param("newStock") int newStock);

    /**
     * 조건부 UPDATE: 재고 확인과 차감을 한 문장으로 처리한다.
     * 반환값이 0이면 재고가 부족하거나 이벤트가 없다.
     */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE EventEntity e
               SET e.remainingStock = e.remainingStock - :quantity
             WHERE e.eventId = :eventId AND e.remainingStock >= :quantity
            """)
    int decreaseStockIfAvailable(@Param("eventId") String eventId, @Param("quantity") int quantity);

    /**
     * 만료된 주문의 재고를 되돌린다.
     * 버전도 올려야 낙관적 락 전략에서 복구 전에 읽은 값으로 계산한 차감이 복구분을 덮어쓰지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE EventEntity e
               SET e.remainingStock = e.remainingStock + :quantity, e.stockVersion = e.stockVersion + 1
             WHERE e.id = :id
            """)
    int restoreStock(@Param("id") Long id, @Param("quantity") int quantity);
}
