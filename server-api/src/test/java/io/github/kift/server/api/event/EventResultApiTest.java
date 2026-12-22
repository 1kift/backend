package io.github.kift.server.api.event;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.support.ApiTest;
import io.restassured.RestAssured;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

class EventResultApiTest extends ApiTest {

    private static final String USER1_NICKNAME = "사용자1"; // DataInitializer의 user1

    @Autowired OrderRepository orders;
    @Autowired EventRepository events;
    @Autowired ProductRepository products;
    @Autowired UserRepository users;

    private EventEntity event;

    // DatabaseCleanup은 주문과 결제만 비운다. 상품 code와 회원 email·nickname·phone은 unique라서 매번 새 값으로 만든다.
    @BeforeEach
    void givenEvent() {
        String code = "E-" + UUID.randomUUID().toString().substring(0, 8);
        ProductEntity product = products.save(ProductEntity.create(code, "커피 기프티콘", 5_000, 10));
        LocalDateTime now = LocalDateTime.now();
        event = events.save(EventEntity.create(product.getId(), 1_000, 5, now.minusMinutes(10), now.plusHours(1)));
    }

    @Test
    void 로그인한_회원은_상품명_가격_수량을_조회한다() {
        getResult(event.getEventId())
                .statusCode(200)
                .body("data.eventId", equalTo(event.getEventId()))
                .body("data.productName", equalTo("커피 기프티콘"))
                .body("data.price", equalTo(1_000))
                .body("data.totalStock", equalTo(5))
                .body("data.remainingStock", equalTo(5))
                .body("data.winners", hasSize(0));
    }

    @Test
    void 당첨자는_결제_완료한_회원만_선착순으로_보여준다() {
        UserEntity other = givenUser();
        givenPaidOrder(other.getId());
        givenPaidOrder(USER_ID);
        givenOrder(givenUser().getId(), LocalDateTime.now().plusMinutes(1)); // 결제 대기
        OrderEntity expired = givenOrder(givenUser().getId(), LocalDateTime.now().minusMinutes(1));
        expired.expire();
        orders.save(expired);

        getResult(event.getEventId())
                .statusCode(200)
                .body("data.winners.nickname", contains(other.getNickname(), USER1_NICKNAME))
                .body("data.winners.mine", contains(false, true))
                .body("data.winners[0].wonAt", notNullValue());
    }

    @Test
    void 없는_이벤트는_404를_반환한다() {
        getResult(UUID.randomUUID().toString())
                .statusCode(404)
                .body("error.code", equalTo("EVENT_NOT_FOUND"));
    }

    @Test
    void 로그인하지_않으면_401을_반환한다() {
        RestAssured.given()
                .when().get("/api/v1/events/" + event.getEventId() + "/result")
                .then().statusCode(401);
    }

    @Test
    void 일반_회원은_관리자용_이벤트_단건_조회를_할_수_없다() {
        loginRequest()
                .when().get("/api/v1/events/" + event.getEventId())
                .then().statusCode(403);
    }

    private ValidatableResponse getResult(String eventId) {
        return loginRequest()
                .when().get("/api/v1/events/" + eventId + "/result")
                .then();
    }

    private UserEntity givenUser() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String phone = "019" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));
        return users.save(UserEntity.create(suffix + "@test.com", "password", "당첨자", "w-" + suffix, phone));
    }

    private OrderEntity givenOrder(Long userId, LocalDateTime expiredAt) {
        return orders.save(OrderEntity.pending(userId, event.getId(), 1, 1_000, expiredAt));
    }

    private void givenPaidOrder(Long userId) {
        OrderEntity order = givenOrder(userId, LocalDateTime.now().plusMinutes(1));
        order.markPaid();
        orders.save(order);
    }
}
