package io.github.kift.server.api.order.expire;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.server.api.order.redis.RedisStockService;
import io.github.kift.server.api.payment.application.port.out.GatewayPayment;
import io.github.kift.server.api.payment.application.port.out.PaymentGateway;
import io.github.kift.server.api.support.ApiTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 스케줄러 빈은 테스트에서 꺼져 있으므로 직접 만들어 한 번씩 호출한다. */
class OrderExpirationSchedulerTest extends ApiTest {

    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired OrderExpirationService orderExpirationService;
    @Autowired ObjectProvider<RedisStockService> redisStockService;

    @MockitoBean PaymentGateway paymentGateway;

    @Value("${portone.store-id}") String storeId;

    private OrderExpirationScheduler scheduler;

    @BeforeEach
    void createScheduler() {
        scheduler = new OrderExpirationScheduler(orders, orderExpirationService, redisStockService);
    }

    @Test
    void 기한_안에_승인된_결제는_만료_직후에_확인돼도_PAID가_된다() {
        OrderEntity order = givenOrderExpiredSecondsAgo(5);
        payments.save(PaymentEntity.ready("payment-1", order.getId(), USER_ID, 1_000));
        when(paymentGateway.getPayment("payment-1"))
                .thenReturn(new GatewayPayment.Paid("tx-1", 1_000, "KRW", storeId, Instant.now().minusSeconds(7)));   // 만료 2초 전 승인

        scheduler.expireOverdueOrders();   // 결제 확인보다 스케줄러가 먼저 돈다
        loginRequest()
                .body("""
                        {"paymentId": "payment-1"}
                        """)
                .when().post("/api/v1/payments/complete")
                .then().statusCode(200);

        verify(paymentGateway, never()).refund(any(), any());
        assertThat(statusOf(order)).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void 만료_시각에서_30초가_더_지나면_EXPIRED가_된다() {
        OrderEntity order = givenOrderExpiredSecondsAgo(31);

        scheduler.expireOverdueOrders();

        assertThat(statusOf(order)).isEqualTo(OrderStatus.EXPIRED);
    }

    private OrderEntity givenOrderExpiredSecondsAgo(int seconds) {
        return orders.save(OrderEntity.pending(USER_ID, 999_999L, 1, 1_000, LocalDateTime.now().minusSeconds(seconds)));
    }

    private OrderStatus statusOf(OrderEntity order) {
        return orders.findById(order.getId()).orElseThrow().getStatus();
    }
}
