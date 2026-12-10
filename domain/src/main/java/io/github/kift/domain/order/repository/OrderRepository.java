package io.github.kift.domain.order.repository;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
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
