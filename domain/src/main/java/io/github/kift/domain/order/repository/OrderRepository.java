package io.github.kift.domain.order.repository;

import io.github.kift.domain.order.entity.OrderEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;

public interface OrderRepository extends JpaRepository<OrderEntity, Long>  {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OrderEntity> findLockedByOrderNoAndUserId(String orderNo, Long userId);
}
