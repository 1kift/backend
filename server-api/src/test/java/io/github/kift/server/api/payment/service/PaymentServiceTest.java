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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;

class PaymentServiceTest {

    private static final String ORDER_NO = "order-1";
    private static final Long ORDER_ID = 10L;
    private static final Long USER_ID = 1L;

    private final OrderRepository orders = mock(OrderRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PaymentClient portOne = mock(PaymentClient.class);

    private final PaymentService service = new PaymentService(
            payments, orders, mock(PortOneWebhookVerifier.class), users, portOne
    );

    @Test
    void 같은_주문으로_결제를_두_번_준비하면_한_번만_저장하고_같은_결제번호를_반환한다() {
        givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        UserEntity buyer = UserEntity.create(
                "buyer@example.com", "encoded", "홍길동", "길동", "01012345678"
        );
        when(users.findByIdAndDeletedFalse(USER_ID)).thenReturn(Optional.of(buyer));
        when(payments.findByOrderId(ORDER_ID)).thenReturn(Optional.empty());
        when(payments.save(any(PaymentEntity.class)))
                .thenAnswer(call -> call.getArgument(0));

        PreparePaymentResponse first = service.prepare(ORDER_NO, USER_ID);

        ArgumentCaptor<PaymentEntity> captor = ArgumentCaptor.forClass(PaymentEntity.class);
        verify(payments).save(captor.capture());
        PaymentEntity saved = captor.getValue();

        // 두 번째 요청에서는 첫 번째 요청이 저장한 결제가 조회된다.
        when(payments.findByOrderId(ORDER_ID)).thenReturn(Optional.of(saved));
        PreparePaymentResponse second = service.prepare(ORDER_NO, USER_ID);

        assertThat(saved.getOrderId()).isEqualTo(ORDER_ID);
        assertThat(saved.getUserId()).isEqualTo(USER_ID);
        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.READY);
        assertThat(saved.getAmount()).isEqualTo(1_000);
        assertThat(first.totalAmount()).isEqualTo(1_000);
        assertThat(first.paymentId()).isNotBlank().isEqualTo(saved.getPaymentId());
        assertThat(second.paymentId()).isEqualTo(first.paymentId());
        verify(payments, times(1)).save(any(PaymentEntity.class));
    }

    @Test
    void 만료된_주문은_결제를_준비할_수_없다() {
        givenOrderExpiringAt(LocalDateTime.now().minusMinutes(1));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.prepare(ORDER_NO, USER_ID)
        );

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        verifyNoInteractions(payments);
    }

    @Test
    void 다른_회원이_결제_완료를_요청하면_404를_반환하고_포트원을_호출하지_않는다() {
        PaymentEntity payment = PaymentEntity.ready("payment-1", ORDER_ID, USER_ID, 1_000);
        when(payments.findByPaymentId("payment-1")).thenReturn(Optional.of(payment));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.complete("payment-1", 2L)
        );

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.READY);
        verifyNoInteractions(portOne);
    }

    private void givenOrderExpiringAt(LocalDateTime expiresAt) {
        OrderEntity order = OrderEntity.pending(
                ORDER_NO, USER_ID, 20L, 30L, 1, 1_000, expiresAt
        );
        setField(order, "id", ORDER_ID); // 실제 저장 시 DB가 부여하는 주문 PK
        when(orders.findLockedByOrderNoAndUserId(ORDER_NO, USER_ID))
                .thenReturn(Optional.of(order));
    }
}