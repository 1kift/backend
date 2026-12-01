package io.github.kift.server.api.payment.repository;

import io.github.kift.domain.payment.entity.PaymentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRepository extends JpaRepository<PaymentEntity, Long> {
}
