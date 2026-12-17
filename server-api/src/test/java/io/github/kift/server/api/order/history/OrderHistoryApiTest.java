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

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

class OrderHistoryApiTest extends ApiTest {

    private static final Long OTHER_USER_ID = 999L;

    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired EventRepository events;
    @Autowired ProductRepository products;

    private ProductEntity product;
    private EventEntity event; // 마지막 주문의 이벤트

    // DatabaseCleanup은 주문과 결제만 비운다. 상품 code는 unique라서 테스트마다 새 코드로 만든다.
    @BeforeEach
    void givenProduct() {
        String code = "H-" + UUID.randomUUID().toString().substring(0, 8);
        product = products.save(ProductEntity.create(code, "커피 기프티콘", 5_000, 10));
    }

    @Test
    void 내_주문만_최신순으로_조회한다() {
        OrderEntity first = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        OrderEntity second = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        givenOrder(OTHER_USER_ID, LocalDateTime.now().plusMinutes(1));
        OrderEntity third = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));

        getOrders("")
                .statusCode(200)
                .body("data.content.orderNo", contains(third.getOrderNo(), second.getOrderNo(), first.getOrderNo()))
                .body("data.content[0].productName", equalTo("커피 기프티콘"))
                .body("data.content[0].quantity", equalTo(1))
                .body("data.content[0].totalPrice", equalTo(1_000))
                .body("data.totalElements", equalTo(3))
                .body("data.size", equalTo(10));
    }

    @Test
    void 페이지_크기만큼_나눠서_조회한다() {
        givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));

        getOrders("?page=0&size=2")
                .statusCode(200)
                .body("data.content", hasSize(2))
                .body("data.totalElements", equalTo(3))
                .body("data.totalPages", equalTo(2))
                .body("data.hasNext", equalTo(true));

        getOrders("?page=1&size=2")
                .statusCode(200)
                .body("data.content", hasSize(1))
                .body("data.hasNext", equalTo(false));
    }

    @Test
    void 주문마다_표시_상태와_결제_가능_여부를_내려준다() {
        // 결제 완료: 실패한 결제 뒤 성공한 결제
        OrderEntity paid = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        PaymentEntity failedPayment = givenPayment(paid, "payment-failed");
        failedPayment.markFailed("결제창을 닫음");
        payments.save(failedPayment);
        PaymentEntity paidPayment = givenPayment(paid, "payment-paid");
        paidPayment.markPaid("tx-paid");
        payments.save(paidPayment);
        paid.markPaid();
        orders.save(paid);

        // 결제 대기
        OrderEntity awaiting = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));

        // 기한 만료 (스케줄러가 아직 EXPIRED로 바꾸지 않은 상태)
        OrderEntity expired = givenOrder(USER_ID, LocalDateTime.now().minusMinutes(1));

        // 환불됨: 만료 뒤 결제가 와서 자동 환불
        OrderEntity refunded = givenOrder(USER_ID, LocalDateTime.now().minusMinutes(1));
        PaymentEntity cancelled = givenPayment(refunded, "payment-cancelled");
        cancelled.markCancelled("tx-cancelled", "결제 시간이 지나 자동 환불");
        payments.save(cancelled);
        refunded.expire();
        orders.save(refunded);

        ValidatableResponse response = getOrders("").statusCode(200);

        assertSummary(response, refunded, "REFUNDED", false);
        assertSummary(response, expired, "EXPIRED", false);
        assertSummary(response, awaiting, "AWAITING_PAYMENT", true);
        assertSummary(response, paid, "PAID", false);
    }

    @Test
    void 주문이_없으면_빈_목록을_반환한다() {
        getOrders("")
                .statusCode(200)
                .body("data.content", hasSize(0))
                .body("data.totalElements", equalTo(0))
                .body("data.hasNext", equalTo(false));
    }

    @Test
    void 페이지_크기가_범위를_벗어나면_400을_반환한다() {
        getOrders("?size=0").statusCode(400);
        getOrders("?size=101").statusCode(400);
        getOrders("?page=-1").statusCode(400);
    }

    @Test
    void 결제완료_주문_상세는_PAID_결제_정보를_보여준다() {
        OrderEntity order = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        PaymentEntity failed = givenPayment(order, "payment-failed");
        failed.markFailed("결제창을 닫음");
        payments.save(failed);
        PaymentEntity paid = givenPayment(order, "payment-paid");
        paid.markPaid("tx-paid");
        payments.save(paid);
        order.markPaid();
        orders.save(order);

        getOrder(order.getOrderNo())
                .statusCode(200)
                .body("data.orderNo", equalTo(order.getOrderNo()))
                .body("data.displayStatus", equalTo("PAID"))
                .body("data.payable", equalTo(false))
                .body("data.eventId", equalTo(event.getEventId()))
                .body("data.productName", equalTo("커피 기프티콘"))
                .body("data.unitPrice", equalTo(1_000))
                .body("data.quantity", equalTo(1))
                .body("data.totalPrice", equalTo(1_000))
                .body("data.payment.paymentId", equalTo("payment-paid"))
                .body("data.payment.status", equalTo("PAID"))
                .body("data.payment.amount", equalTo(1_000))
                .body("data.payment.payMethod", equalTo("CARD"))
                .body("data.payment.processedAt", notNullValue())
                .body("data.payment.refundReason", nullValue());
    }

    @Test
    void 환불된_주문_상세는_CANCELLED_결제와_환불_사유를_보여준다() {
        OrderEntity order = givenOrder(USER_ID, LocalDateTime.now().minusMinutes(1));
        PaymentEntity failed = givenPayment(order, "payment-failed");
        failed.markFailed("결제창을 닫음");
        payments.save(failed);
        PaymentEntity cancelled = givenPayment(order, "payment-cancelled");
        cancelled.markCancelled("tx-cancelled", "결제 시간이 지나 자동 환불");
        payments.save(cancelled);
        order.expire();
        orders.save(order);

        getOrder(order.getOrderNo())
                .statusCode(200)
                .body("data.displayStatus", equalTo("REFUNDED"))
                .body("data.payable", equalTo(false))
                .body("data.payment.paymentId", equalTo("payment-cancelled"))
                .body("data.payment.status", equalTo("CANCELLED"))
                .body("data.payment.refundReason", equalTo("결제 시간이 지나 자동 환불"));
    }

    @Test
    void 결제대기_주문_상세는_결제할_수_있고_결제_정보가_없다() {
        OrderEntity order = givenOrder(USER_ID, LocalDateTime.now().plusMinutes(1));
        givenPayment(order, "payment-ready"); // 결제창만 연 상태

        getOrder(order.getOrderNo())
                .statusCode(200)
                .body("data.displayStatus", equalTo("AWAITING_PAYMENT"))
                .body("data.payable", equalTo(true))
                .body("data.expiredAt", notNullValue())
                .body("data.payment", nullValue());
    }

    @Test
    void 다른_회원의_주문이나_없는_주문의_상세는_404를_반환한다() {
        OrderEntity others = givenOrder(OTHER_USER_ID, LocalDateTime.now().plusMinutes(1));

        getOrder(others.getOrderNo())
                .statusCode(404)
                .body("error.code", equalTo("ORDER_NOT_FOUND"));
        getOrder("no-such-order")
                .statusCode(404)
                .body("error.code", equalTo("ORDER_NOT_FOUND"));
    }

    private ValidatableResponse getOrder(String orderNo) {
        return loginRequest()
                .when().get("/api/v1/orders/" + orderNo)
                .then();
    }

    private ValidatableResponse getOrders(String query) {
        return loginRequest()
                .when().get("/api/v1/orders" + query)
                .then();
    }

    private void assertSummary(ValidatableResponse response, OrderEntity order, String displayStatus, boolean payable) {
        String path = "data.content.find { it.orderNo == '" + order.getOrderNo() + "' }";
        response.body(path + ".displayStatus", equalTo(displayStatus))
                .body(path + ".payable", equalTo(payable));
    }

    // 같은 계정은 한 이벤트에 유효한 주문을 하나만 가질 수 있어서 주문마다 새 이벤트를 만든다.
    private OrderEntity givenOrder(Long userId, LocalDateTime expiredAt) {
        LocalDateTime now = LocalDateTime.now();
        event = events.save(EventEntity.create(product.getId(), 1_000, 5, now.minusMinutes(10), now.plusHours(1)));
        return orders.save(OrderEntity.pending(userId, event.getId(), 1, 1_000, expiredAt));
    }

    private PaymentEntity givenPayment(OrderEntity order, String paymentId) {
        return payments.save(PaymentEntity.ready(paymentId, order.getId(), order.getUserId(), 1_000));
    }
}
