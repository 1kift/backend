package io.github.kift.server.api.order.history;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.support.ApiTest;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

class OrderCheckoutApiTest extends ApiTest {

    private static final Long OTHER_USER_ID = 999L;

    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired EventRepository events;
    @Autowired ProductRepository products;

    private EventEntity event;

    // DatabaseCleanup은 주문과 결제만 비운다. 상품 code는 unique라서 테스트마다 새 코드로 만든다.
    @BeforeEach
    void givenEvent() {
        String code = "C-" + UUID.randomUUID().toString().substring(0, 8);
        ProductEntity product = products.save(ProductEntity.create(code, "커피 기프티콘", 5_000, 10));
        LocalDateTime now = LocalDateTime.now();
        event = events.save(EventEntity.create(product.getId(), 1_000, 5, now.minusMinutes(10), now.plusHours(1)));
    }

    @Test
    void 결제_대기_주문은_주문_정보와_구매자_정보를_보여주고_결제할_수_있다() {
        OrderEntity order = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));

        ValidatableResponse response = getCheckout(order.getOrderNo())
                .statusCode(200)
                .body("data.orderNo", equalTo(order.getOrderNo()))
                .body("data.orderedAt", notNullValue())
                .body("data.productName", equalTo("커피 기프티콘"))
                .body("data.unitPrice", equalTo(1_000))
                .body("data.quantity", equalTo(1))
                .body("data.totalPrice", equalTo(1_000))
                .body("data.displayStatus", equalTo("AWAITING_PAYMENT"))
                .body("data.payable", equalTo(true))
                .body("data.pendingPaymentId", nullValue())
                .body("data.buyer.name", equalTo("김유저"))       // DataInitializer의 user1
                .body("data.buyer.phone", equalTo("010-****-2222"))
                .body("data.buyer.email", equalTo("user1@gmail.com"));

        LocalDateTime expiredAt = LocalDateTime.parse(response.extract().path("data.expiredAt"));
        LocalDateTime serverTime = LocalDateTime.parse(response.extract().path("data.serverTime"));
        assertThat(expiredAt).isAfter(serverTime);
    }

    @Test
    void 결제창을_열었다_닫은_주문은_READY_결제의_paymentId를_내려준다() {
        OrderEntity order = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        payments.save(PaymentEntity.ready("payment-ready", order.getId(), USER_ID, 1_000));

        getCheckout(order.getOrderNo())
                .statusCode(200)
                .body("data.displayStatus", equalTo("AWAITING_PAYMENT"))
                .body("data.payable", equalTo(true))
                .body("data.pendingPaymentId", equalTo("payment-ready"));
    }

    @Test
    void 만료된_주문도_200으로_내려주고_결제할_수_없다() {
        OrderEntity order = givenOrder(USER_ID, LocalDateTime.now().minusMinutes(1));
        payments.save(PaymentEntity.ready("payment-ready", order.getId(), USER_ID, 1_000));

        getCheckout(order.getOrderNo())
                .statusCode(200)
                .body("data.displayStatus", equalTo("EXPIRED"))
                .body("data.payable", equalTo(false))
                .body("data.pendingPaymentId", nullValue());
    }

    @Test
    void 이미_결제된_주문도_200으로_내려주고_결제할_수_없다() {
        OrderEntity order = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        PaymentEntity paid = PaymentEntity.ready("payment-paid", order.getId(), USER_ID, 1_000);
        paid.markPaid("tx-paid");
        payments.save(paid);
        order.markPaid();
        orders.save(order);

        getCheckout(order.getOrderNo())
                .statusCode(200)
                .body("data.displayStatus", equalTo("PAID"))
                .body("data.payable", equalTo(false))
                .body("data.pendingPaymentId", nullValue());
    }

    @Test
    void 다른_회원의_주문이나_없는_주문은_404를_반환한다() {
        OrderEntity others = givenOrder(OTHER_USER_ID, LocalDateTime.now().plusMinutes(1));

        getCheckout(others.getOrderNo())
                .statusCode(404)
                .body("error.code", equalTo("ORDER_NOT_FOUND"));
        getCheckout("no-such-order")
                .statusCode(404)
                .body("error.code", equalTo("ORDER_NOT_FOUND"));
    }

    private ValidatableResponse getCheckout(String orderNo) {
        return loginRequest()
                .when().get("/api/v1/orders/" + orderNo + "/checkout")
                .then();
    }

    private OrderEntity givenOrder(Long userId, LocalDateTime expiredAt) {
        return orders.save(OrderEntity.pending(userId, event.getId(), 1, 1_000, expiredAt));
    }
}
