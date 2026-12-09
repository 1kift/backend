package io.github.kift.server.api.orders.service;

import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.support.ApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class OrderApiTest extends ApiTest {

    @Autowired OrderRepository orders;

    @Test
    void 주문을_생성하면_1분간_유효한_쿠폰_한_장의_주문을_저장한다() {
        LocalDateTime earliestExpiry = LocalDateTime.now().plusMinutes(1);

        String orderNo = loginRequest()
                .body("""
                        {"eventId": 20, "productId": 30}
                        """)
                .when().post("/api/v1/orders")
                .then().statusCode(201)
                .extract().path("data.orderNo");

        LocalDateTime latestExpiry = LocalDateTime.now().plusMinutes(1);

        assertThat(orders.findAll()).singleElement().satisfies(order -> {
            assertThat(order.getOrderNo()).isEqualTo(orderNo);
            assertThat(order.getUserId()).isEqualTo(USER_ID);
            assertThat(order.getEventId()).isEqualTo(20L);
            assertThat(order.getProductId()).isEqualTo(30L);
            assertThat(order.getQuantity()).isEqualTo(1);
            assertThat(order.getTotalPrice()).isEqualTo(1_000);
            assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
            assertThat(order.getExpiredAt()).isBetween(earliestExpiry, latestExpiry);
        });
    }
}
