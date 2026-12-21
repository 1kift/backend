package io.github.kift.server.api.payment.service;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.entity.PaymentStatus;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.payment.application.port.out.GatewayPayment;
import io.github.kift.server.api.payment.application.port.out.PaymentGateway;
import io.github.kift.server.api.support.ApiTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PaymentApiTest extends ApiTest {

    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired EventRepository events;
    @Autowired ProductRepository products;

    // 이벤트는 테스트마다 비우지 않아 작은 번호는 다른 테스트가 만들었을 수 있다.
    private static final Long MISSING_EVENT_ID = 999_999L;

    @MockitoBean PaymentGateway paymentGateway;

    @Value("${portone.store-id}") String storeId;
    @Value("${portone.webhook-secret}") String webhookSecret;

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
        verifyNoInteractions(paymentGateway);
    }

    @Test
    void PG_오류와_미결제가_확인되면_주문은_유지하고_재결제에_새_번호를_발급한다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        String first = prepare(order).statusCode(200).extract().path("data.paymentId");
        when(paymentGateway.getPayment(first)).thenReturn(new GatewayPayment.NotPaid());

        complete(first, "FAILURE_TYPE_PG").statusCode(200)
                .body("data.paymentId", equalTo(first))
                .body("data.orderNo", equalTo(order.getOrderNo()))
                .body("data.status", equalTo("FAILED"));

        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.FAILED);
        String retry = prepare(order).statusCode(200).extract().path("data.paymentId");
        assertThat(retry).isNotBlank().isNotEqualTo(first);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"FAILURE_TYPE_SDK", "UNKNOWN"})
    void PG_오류가_없으면_미결제_번호를_그대로_사용한다(String code) {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        String first = prepare(order).statusCode(200).extract().path("data.paymentId");
        when(paymentGateway.getPayment(first)).thenReturn(new GatewayPayment.NotPaid());

        complete(first, code).statusCode(200).body("data.status", equalTo("READY"));

        prepare(order).statusCode(200).body("data.paymentId", equalTo(first));
    }

    @Test
    void PG_오류가_있어도_승인_대기는_READY로_두고_승인되면_PAID로_처리한다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        String paymentId = prepare(order).statusCode(200).extract().path("data.paymentId");
        when(paymentGateway.getPayment(paymentId))
                .thenReturn(new GatewayPayment.Unsettled("PayPendingPayment"))
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now()));

        complete(paymentId, "FAILURE_TYPE_PG").statusCode(200).body("data.status", equalTo("READY"));
        complete(paymentId, "FAILURE_TYPE_PG").statusCode(200).body("data.status", equalTo("PAID"));

        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void PG_오류가_있어도_포트원_조회에_실패하면_결제를_종료하지_않는다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        String paymentId = prepare(order).statusCode(200).extract().path("data.paymentId");
        when(paymentGateway.getPayment(paymentId)).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));

        complete(paymentId, "FAILURE_TYPE_PG").statusCode(502);

        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.READY);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void PG_오류로_실패한_뒤_승인_웹훅이_오면_실제_결제를_반영한다() throws Exception {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        payments.save(PaymentEntity.ready("payment-1", order.getId(), USER_ID, 1_000));
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.NotPaid())
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now()));

        complete("payment-1", "FAILURE_TYPE_PG").statusCode(200).body("data.status", equalTo("FAILED"));
        sendPaidWebhook(webhookSecret).statusCode(200);

        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void 결제에_성공하면_결제와_주문이_모두_PAID가_된다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        payments.save(PaymentEntity.ready("payment-1", order.getId(), USER_ID, 1_000));
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now()));

        loginRequest()
                .body("""
                        {"paymentId": "payment-1"}
                        """)
                .when().post("/api/v1/payments/complete")
                .then().statusCode(200);

        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        verify(paymentGateway, never()).refund(any(), any());
    }

    @Test
    void 주문이_만료된_뒤_결제되면_환불하고_결제는_CANCELLED가_된다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().minusHours(1));
        payments.save(PaymentEntity.ready("payment-1", order.getId(), USER_ID, 1_000));
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now()));

        loginRequest()
                .body("""
                        {"paymentId": "payment-1"}
                        """)
                .when().post("/api/v1/payments/complete")
                .then().statusCode(200);

        verify(paymentGateway).refund("payment-1", "결제 시간이 지나 자동 환불");
        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void 이미_만료된_주문에_결제가_확인되면_환불하고_주문은_EXPIRED로_남는다() {
        // 만료 시각은 아직 안 지났지만 상태가 EXPIRED: paidAt 검사가 아니라 상태 가드가 환불하는지 본다.
        OrderEntity order = OrderEntity.pending(USER_ID, 20L, 1, 1_000, LocalDateTime.now().plusHours(1));
        order.expire();
        orders.save(order);
        payments.save(PaymentEntity.ready("payment-1", order.getId(), USER_ID, 1_000));
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now()));

        loginRequest()
                .body("""
                        {"paymentId": "payment-1"}
                        """)
                .when().post("/api/v1/payments/complete")
                .then().statusCode(200);

        verify(paymentGateway).refund("payment-1", "주문이 만료되어 자동 환불");
        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.EXPIRED);
    }

    @Test
    void 결제_완료_웹훅이_두_번_와도_포트원은_한_번만_조회하고_PAID가_된다() throws Exception {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1));
        payments.save(PaymentEntity.ready("payment-1", order.getId(), USER_ID, 1_000));
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now()));

        sendPaidWebhook(webhookSecret).statusCode(200);
        sendPaidWebhook(webhookSecret).statusCode(200);

        verify(paymentGateway).getPayment("payment-1");
        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void 서명이_틀린_웹훅은_401을_반환하고_포트원을_호출하지_않는다() throws Exception {
        payments.save(PaymentEntity.ready("payment-1", 10L, USER_ID, 1_000));

        sendPaidWebhook("d3Jvbmc=").statusCode(401);

        assertThat(payments.findByOrderId(10L).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.READY);
        verifyNoInteractions(paymentGateway);
    }

    @Test
    void 결제가_끝난_뒤_포트원에서_취소되면_결제만_CANCELLED가_된다() throws Exception {
        OrderEntity order = givenPaidOrder();
        when(paymentGateway.getPayment("payment-1")).thenReturn(new GatewayPayment.Cancelled("tx-1"));

        sendWebhook("Transaction.Cancelled", webhookSecret).statusCode(200);
        sendWebhook("Transaction.Cancelled", webhookSecret).statusCode(200);   // 다시 와도 결과가 같다

        verify(paymentGateway).getPayment("payment-1");
        verify(paymentGateway, never()).refund(any(), any());
        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void 취소_웹훅이_와도_포트원_조회가_취소가_아니면_바꾸지_않고_409를_반환한다() throws Exception {
        OrderEntity order = givenPaidOrder();
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now()));

        sendWebhook("Transaction.Cancelled", webhookSecret).statusCode(409);

        verify(paymentGateway, never()).refund(any(), any());
        assertThat(payments.findByOrderId(order.getId()).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    private OrderEntity givenPaidOrder() {
        OrderEntity order = OrderEntity.pending(USER_ID, 20L, 1, 1_000, LocalDateTime.now().plusHours(1));
        order.markPaid();
        orders.save(order);
        PaymentEntity payment = PaymentEntity.ready("payment-1", order.getId(), USER_ID, 1_000);
        payment.markPaid("tx-1");
        payments.save(payment);
        return order;
    }

    private ValidatableResponse sendPaidWebhook(String secret) throws Exception {
        return sendWebhook("Transaction.Paid", secret);
    }

    // 포트원처럼 "id.timestamp.body"를 HMAC-SHA256으로 서명해서 보낸다
    private ValidatableResponse sendWebhook(String type, String secret) throws Exception {
        String body = """
                {"type": "%s", "timestamp": "%s",
                 "data": {"paymentId": "payment-1", "transactionId": "tx-1", "storeId": "%s", "cancellationId": "cancel-1"}}
                """.formatted(type, Instant.now(), storeId);
        long timestamp = Instant.now().getEpochSecond();

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(secret.replace("whsec_", "")), "HmacSHA256"));
        byte[] signature = mac.doFinal(("webhook-1." + timestamp + "." + body).getBytes(StandardCharsets.UTF_8));

        return RestAssured.given()
                .contentType(ContentType.JSON)
                .header("webhook-id", "webhook-1")
                .header("webhook-timestamp", timestamp)
                .header("webhook-signature", "v1," + Base64.getEncoder().encodeToString(signature))
                .body(body)
                .when().post("/api/v1/payments/webhook")
                .then();
    }

    @Test
    void 결제_준비의_주문명은_상품명이다() {
        // DatabaseCleanup은 주문과 결제만 비운다. 상품 code는 unique라서 테스트마다 새 코드로 만든다.
        String code = "P-" + UUID.randomUUID().toString().substring(0, 8);
        ProductEntity product = products.save(ProductEntity.create(code, "치킨 기프티콘", 30_000, 5));
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = events.save(EventEntity.create(product.getId(), 1_000, 5, now.minusMinutes(10), now.plusHours(1)));
        OrderEntity order = orders.save(OrderEntity.pending(USER_ID, event.getId(), 1, 1_000, now.plusHours(1)));

        prepare(order).statusCode(200)
                .body("data.orderName", equalTo("치킨 기프티콘"));
    }

    @Test
    void 상품을_찾지_못하면_기본_주문명으로_결제를_준비한다() {
        OrderEntity order = givenOrderExpiringAt(LocalDateTime.now().plusHours(1)); // 없는 이벤트의 주문

        prepare(order).statusCode(200)
                .body("data.orderName", equalTo("1K Gift 쿠폰"));
    }

    private ValidatableResponse complete(String paymentId, String code) {
        return loginRequest()
                .body(code == null ? Map.of("paymentId", paymentId) : Map.of("paymentId", paymentId, "code", code))
                .when().post("/api/v1/payments/complete")
                .then();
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
                USER_ID, MISSING_EVENT_ID, 1, 1_000, expiresAt
        ));
    }
}
