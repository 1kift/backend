package io.github.kift.server.api.payment.service;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.server.api.support.ApiTest;
import io.portone.sdk.server.payment.PaymentClient;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.Mockito.verifyNoInteractions;

class PaymentApiTest extends ApiTest {

    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;

    @MockitoBean PaymentClient portOne;

    @Test
    void 같은_주문으로_결제를_두_번_준비하면_한_번만_저장하고_같은_결제번호를_반환한다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));

        String first = prepare(order).statusCode(200)
                .body("data.totalAmount", equalTo(1_000))
                .extract().path("data.paymentId");
        String second = prepare(order).statusCode(200)
                .extract().path("data.paymentId");

        assertThat(first).isNotBlank().isEqualTo(second);
        assertThat(payments.findAll()).singleElement().satisfies(saved -> {
            assertThat(saved.getOrderId()).isEqualTo(order.getId());
            assertThat(saved.getUserId()).isEqualTo(USER_ID);
            assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.READY);
            assertThat(saved.getAmount()).isEqualTo(1_000);
        });
    }

    @Test
    void 만료된_주문은_결제를_준비할_수_없다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().minusHours(1));

        prepare(order).statusCode(409);

        assertThat(payments.count()).isZero();
    }

    @Test
    void 다른_회원의_결제를_완료_요청하면_404를_반환하고_포트원을_호출하지_않는다() {
        payments.save(PaymentEntity.ready("payment-1", 10L, 999L, 1_000)); // 999번 회원의 결제

        loginRequest()
                .body("""
                        {"paymentId": "payment-1"}
                        """)
                .when().post("/api/v1/payments/complete")
                .then().statusCode(404);

        PaymentEntity payment = payments.findByOrderId(10L).orElseThrow();
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.READY);
        verifyNoInteractions(portOne);
    }

    private ValidatableResponse prepare(OrderEntity order) {
        return loginRequest()
                .body("""
                        {"orderNo": "%s"}
                        """.formatted(order.getOrderNo()))
                .when().post("/api/v1/payments")
                .then();
    }

    private OrderEntity givenOrderExpiringAt(LocalDateTime expiresAt) {
        return orders.save(OrderEntity.pending(
                "order-1", USER_ID, 20L, 30L, 1, 1_000, expiresAt
        ));
    }
}
