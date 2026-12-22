package io.github.kift.domain.payment.repository;

import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<PaymentEntity, Long> {
    Optional<PaymentEntity> findByOrderId(Long orderId);
    Optional<PaymentEntity> findByOrderIdAndPaymentStatus(Long orderId, PaymentStatus paymentStatus);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PaymentEntity> findByPaymentId(String paymentId);

    // 주문은 만료됐는데 READY로 남은 결제 번호. 락 없이 찾고, 상태는 findByPaymentId로 잠근 뒤 다시 확인한다.
    @Query("""
            SELECT p.paymentId FROM PaymentEntity p JOIN OrderEntity o ON o.id = p.orderId
             WHERE p.paymentStatus = PaymentStatus.READY
               AND o.status = OrderStatus.EXPIRED AND o.expiredAt < :before
               AND p.paymentId > :afterPaymentId
             ORDER BY p.paymentId
            """)
    List<String> findUnfinishedPaymentIds(@Param("before") LocalDateTime before,
                                          @Param("afterPaymentId") String afterPaymentId, Limit limit);

    // 주문 내역 조회용. 한 주문에 결제가 여러 건일 수 있다 (FAILED 후 재시도, CANCELLED 자동 환불).
    List<PaymentEntity> findAllByOrderIdIn(Collection<Long> orderIds);
    List<PaymentEntity> findAllByOrderId(Long orderId);
}
