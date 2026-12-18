package io.github.kift.server.api.order;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.support.ApiTest;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

/**
 * 이미 유효한 주문이 있는 계정이 다시 주문하면 409 ALREADY_ORDERED와 함께 기존 주문 정보를 받는다.
 */
class AlreadyOrderedApiTest extends ApiTest {

    @Autowired OrderRepository orders;
    @Autowired EventRepository events;
    @Autowired ProductRepository products;

    private EventEntity event;

    // DatabaseCleanup은 주문과 결제만 비운다. 상품 code는 unique라서 테스트마다 새 코드로 만든다.
    @BeforeEach
    void givenEvent() {
        String code = "A-" + UUID.randomUUID().toString().substring(0, 8);
        ProductEntity product = products.save(ProductEntity.create(code, "커피 기프티콘", 5_000, 10));
        LocalDateTime now = LocalDateTime.now();
        event = events.save(EventEntity.create(product.getId(), 1_000, 5, now.minusMinutes(10), now.plusHours(1)));
    }

    @Test
    void 결제_대기_주문이_있으면_그_주문으로_결제를_이어갈_수_있게_정보를_준다() {
        String orderNo = order().statusCode(201).extract().path("data.orderNo");

        order().statusCode(409)
                .body("success", equalTo(false))
                .body("error.code", equalTo("ALREADY_ORDERED"))
                .body("error.message", equalTo("결제를 기다리는 주문이 있습니다. 결제를 이어서 진행해 주세요."))
                .body("data.orderNo", equalTo(orderNo))
                .body("data.displayStatus", equalTo("AWAITING_PAYMENT"))
                .body("data.payable", equalTo(true))
                .body("data.expiredAt", notNullValue());
    }

    @Test
    void 결제를_마친_주문이_있으면_이미_참여했다고_알려_준다() {
        OrderEntity paid = OrderEntity.pending(USER_ID, event.getId(), 1, 1_000, LocalDateTime.now().plusMinutes(1));
        paid.markPaid();
        orders.save(paid);

        order().statusCode(409)
                .body("error.code", equalTo("ALREADY_ORDERED"))
                .body("error.message", equalTo("이미 참여한 이벤트입니다."))
                .body("data.orderNo", equalTo(paid.getOrderNo()))
                .body("data.displayStatus", equalTo("PAID"))
                .body("data.payable", equalTo(false));
    }

    @Test
    void 결제_기한이_지났지만_아직_만료_처리_전이면_잠시_후_다시_시도하라고_알려_준다() {
        // 테스트 프로필은 만료 스케줄러를 끄므로 기한 지난 PENDING이 그대로 남는다.
        OrderEntity overdue = orders.save(
                OrderEntity.pending(USER_ID, event.getId(), 1, 1_000, LocalDateTime.now().minusSeconds(10)));

        order().statusCode(409)
                .body("error.code", equalTo("ALREADY_ORDERED"))
                .body("error.message", equalTo("이전 주문의 결제 기한이 지나 만료 처리 중입니다. 잠시 후 다시 시도해 주세요."))
                .body("data.orderNo", equalTo(overdue.getOrderNo()))
                .body("data.displayStatus", equalTo("EXPIRED"))
                .body("data.payable", equalTo(false));
    }

    private ValidatableResponse order() {
        return loginRequest()
                .body(Map.of("eventId", event.getEventId()))
                .when().post("/api/v1/orders")
                .then();
    }
}
