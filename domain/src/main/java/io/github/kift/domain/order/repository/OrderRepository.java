package io.github.kift.domain.order.repository;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<OrderEntity, Long>  {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OrderEntity> findLockedByOrderNoAndUserId(String orderNo, Long userId);

    // 주문 내역 목록 (락 없음). 정렬은 Pageable로 받는다.
    Page<OrderEntity> findByUserId(Long userId, Pageable pageable);

    // 주문 상세 (락 없음). 남의 주문은 조회되지 않는다.
    Optional<OrderEntity> findByOrderNoAndUserId(String orderNo, Long userId);

    // 이벤트 결과의 당첨자 (락 없음). 주문 생성 순 = 재고 선점에 먼저 성공한 순서.
    List<OrderEntity> findByEventIdAndStatusOrderByCreatedAtAscIdAsc(Long eventId, OrderStatus status);

    /**
     * 이 계정이 이 이벤트에 갖고 있는 유효한 주문(PENDING, PAID). 유니크 제약 때문에 많아야 1건이다. 락 없이 읽는다.
     * 재고를 줄이기 전에 중복 요청을 싸게 걸러내고, 409 응답에 기존 주문 정보를 붙이는 데 쓴다.
     * 동시 요청까지 막는 것은 유니크 제약(uk_orders_user_active_event)이다.
     * orders의 (user_id, active_event_id) 유니크 인덱스와 event.event_id 유니크 인덱스를 탄다.
     */
    @Query("""
            SELECT o FROM OrderEntity o
             WHERE o.userId = :userId
               AND o.activeEventId = (SELECT e.id FROM EventEntity e WHERE e.eventId = :eventId)
            """)
    Optional<OrderEntity> findActiveOrder(@Param("userId") Long userId, @Param("eventId") String eventId);

    // 이 이벤트에 유효한 주문(PENDING, PAID)을 가진 계정. Redis 참여자 SET을 DB 기준으로 다시 채울 때 쓴다 (락 없음).
    // event_id로 시작하는 idx_orders_event_status 인덱스를 탄다.
    @Query("SELECT o.userId FROM OrderEntity o WHERE o.eventId = :eventId AND o.activeEventId IS NOT NULL")
    List<Long> findUserIdsWithActiveOrder(@Param("eventId") Long eventId);

    // 만료 스케줄러가 처리할 주문 id. 락 없이 조회하고, 주문마다 findForUpdateById로 다시 확인한다.
    @Query("""
            SELECT o.id FROM OrderEntity o
             WHERE o.status = :status AND o.expiredAt < :threshold
             ORDER BY o.id
            """)
    List<Long> findIdsToExpire(@Param("status") OrderStatus status,
                               @Param("threshold") LocalDateTime threshold,
                               Limit limit);

    // 만료 처리와 결제 확인이 같은 주문을 동시에 바꾸지 못하게 row 락을 건다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrderEntity o WHERE o.id = :id")
    Optional<OrderEntity> findForUpdateById(@Param("id") Long id);
}
