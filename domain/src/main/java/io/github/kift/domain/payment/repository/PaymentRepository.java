package io.github.kift.domain.payment.repository;

import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;

public interface PaymentRepository extends JpaRepository<PaymentEntity, Long> {
    Optional<PaymentEntity> findByOrderId(Long orderId);
    Optional<PaymentEntity> findByOrderIdAndPaymentStatus(Long orderId, PaymentStatus paymentStatus);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PaymentEntity> findByPaymentId(String paymentId);
}
