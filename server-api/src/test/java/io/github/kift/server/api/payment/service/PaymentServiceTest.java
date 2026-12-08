package io.github.kift.server.api.payment.service;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.payment.dto.PreparePaymentResponse;
import io.github.kift.server.api.payment.portone.PortOneWebhookVerifier;
import io.portone.sdk.server.payment.PaymentClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.coyote.Response;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RequiredArgsConstructor
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class PaymentServiceTest {

    private static final String ORDER_NO = "order-1";
    private static final Long ORDER_ID = 10L;
    private static final Long USER_ID = 1L;

    private final PaymentService service;
    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final UserRepository users;

    @MockitoBean PaymentClient portOne;
    @MockitoBean PortOneWebhookVerifier webhookVerifier;


    @Test
    void 같은_주문으로_결제를_두_번_준비하면_한_번만_저장하고_같은_결제번호를_반환한다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        long countBefore = payments.count();

        PreparePaymentResponse first = service.prepare(order.getOrderNo(), order.getUserId());
        PreparePaymentResponse second = service.prepare(order.getOrderNo(), order.getUserId());

        PaymentEntity saved = payments.findByOrderId(order.getId()).orElseThrow();

        assertThat(payments.count()).isEqualTo(countBefore + 1);
        assertThat(saved.getOrderId()).isEqualTo(order.getId());
        assertThat(saved.getUserId()).isEqualTo(order.getUserId());
        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.READY);
        assertThat(saved.getAmount()).isEqualTo(1_000);
        assertThat(first.totalAmount()).isEqualTo(1_000);
        assertThat(first.paymentId()).isEqualTo(second.paymentId());
    }

    @Test
    void 만료된_주문은_결제를_준비할_수_없다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().minusHours(1));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,() -> service.prepare(order.getOrderNo(), order.getUserId()));

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(payments.findByOrderId(order.getId())).isEmpty();
    }

    @Test
    void 다른_회원이_결제_완료를_요청하면_404를_반환하고_포트원을_호출하지_않는다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        PaymentEntity payment = payments.save(PaymentEntity.ready(
                "payment-1",order.getId(), order.getUserId(), 1_000
        ));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.complete(payment.getPaymentId(), payment.getUserId() + 1L)
        );

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.READY);
        verifyNoInteractions(portOne);
    }

    private OrderEntity givenOrderExpiringAt(LocalDateTime expiresAt) {
        UserEntity buyer = users.save(UserEntity.create(
                "test@example.com","encoded","홍길동","길동","01000001111"
        ));

        return orders.save(OrderEntity.pending(
                ORDER_NO, buyer.getId(),20L,30L,1,1_000,expiresAt
        ));
    }
}