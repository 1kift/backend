package io.github.kift.server.api.order;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.server.api.support.ApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.Map;

import static org.hamcrest.Matchers.equalTo;

class OrderPriceApiTest extends ApiTest {

    @Autowired EventRepository events;

    @Test
    void 이벤트_가격이_달라도_주문과_결제_금액은_1000원이다() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = events.save(EventEntity.create(1L, 5_000, 5, now.minusMinutes(10), now.plusHours(1)));

        String orderNo = loginRequest()
                .body(Map.of("eventId", event.getEventId()))
                .when().post("/api/v1/orders")
                .then().statusCode(201)
                .body("data.totalPrice", equalTo(1_000))
                .extract().path("data.orderNo");

        loginRequest()
                .body(Map.of("orderNo", orderNo))
                .when().post("/api/v1/payments")
                .then().statusCode(200)
                .body("data.totalAmount", equalTo(1_000));
    }
}
