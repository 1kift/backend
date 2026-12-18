package io.github.kift.server.api.order.concurrency;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.MySqlContainerTestSupport;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.expire.OrderExpirationService;
import io.github.kift.server.api.order.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 계정 하나는 이벤트 하나에 유효한 주문(PENDING, PAID)을 1건만 갖는다 (docs/order/one-order-per-user.md).
 */
@TestPropertySource(properties = {
        "kift.order.stock-strategy=conditional-update",
        "kift.order.expiration.enabled=false"
})
class OneOrderPerUserTest extends MySqlContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(OneOrderPerUserTest.class);

    private static final Long USER_ID = 1L;
    private static final int STOCK = 5;

    @Autowired OrderService orderService;
    @Autowired OrderExpirationService orderExpirationService;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    @AfterEach
    void cleanUp() {
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("같은 계정이 동시에 100번 요청해도 주문은 1건이고 재고도 1개만 줄어든다")
    void only_one_order_when_same_user_requests_concurrently() throws InterruptedException {
        EventEntity event = saveEvent();

        ConcurrencyRunner.Result result = ConcurrencyRunner.run(100,
                i -> orderService.create(USER_ID, event.getEventId()));

        log.info("[같은 계정 동시 요청] {}", result);
        assertThat(result.success()).isEqualTo(1);
        assertThat(result.failures()).containsOnlyKeys("ALREADY_ORDERED");
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(remainingStockOf(event)).isEqualTo(STOCK - 1);
    }

    @Test
    @DisplayName("결제를 완료한 계정은 다시 주문할 수 없고 재고도 그대로다")
    void paid_user_cannot_order_again() {
        EventEntity event = saveEvent();
        orderService.create(USER_ID, event.getEventId());
        OrderEntity order = orderRepository.findAll().getFirst();
        order.markPaid();
        orderRepository.save(order);

        assertThatThrownBy(() -> orderService.create(USER_ID, event.getEventId()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ALREADY_ORDERED));

        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(remainingStockOf(event)).isEqualTo(STOCK - 1);
    }

    @Test
    @DisplayName("주문이 만료되면 같은 이벤트에 다시 주문할 수 있고, 여러 번 만료돼도 된다")
    void can_order_again_after_expiration() {
        EventEntity event = saveEvent();

        for (int i = 0; i < 2; i++) {
            orderService.create(USER_ID, event.getEventId());
            OrderEntity pending = pendingOrdersOf(event).getFirst();
            orderExpirationService.expire(pending.getId(), pending.getExpiredAt().plusSeconds(1));
        }
        orderService.create(USER_ID, event.getEventId());

        assertThat(orderRepository.count()).isEqualTo(3);
        assertThat(pendingOrdersOf(event)).hasSize(1);
        assertThat(remainingStockOf(event)).isEqualTo(STOCK - 1);
    }

    @Test
    @DisplayName("사전 조회는 유효한 주문이 있을 때만 true이고, 만료되거나 다른 이벤트·계정이면 false다")
    void exists_active_order_only_for_pending_or_paid() {
        EventEntity event = saveEvent();
        EventEntity other = saveEvent();
        assertThat(orderRepository.existsActiveOrder(USER_ID, event.getEventId())).isFalse();

        orderService.create(USER_ID, event.getEventId());
        assertThat(orderRepository.existsActiveOrder(USER_ID, event.getEventId())).isTrue();
        assertThat(orderRepository.existsActiveOrder(USER_ID, other.getEventId())).isFalse();
        assertThat(orderRepository.existsActiveOrder(USER_ID + 1, event.getEventId())).isFalse();
        assertThat(orderRepository.existsActiveOrder(USER_ID, "no-such-event")).isFalse();

        OrderEntity pending = pendingOrdersOf(event).getFirst();
        orderExpirationService.expire(pending.getId(), pending.getExpiredAt().plusSeconds(1));
        assertThat(orderRepository.existsActiveOrder(USER_ID, event.getEventId())).isFalse();
    }

    @Test
    @DisplayName("같은 계정이라도 다른 이벤트에는 주문할 수 있다")
    void can_order_other_event() {
        orderService.create(USER_ID, saveEvent().getEventId());
        orderService.create(USER_ID, saveEvent().getEventId());

        assertThat(orderRepository.count()).isEqualTo(2);
    }

    @Test
    @DisplayName("만료 처리와 같은 계정의 재주문이 겹쳐도 데드락이 나지 않는다")
    void no_deadlock_between_expiration_and_reorder() throws InterruptedException {
        for (int round = 0; round < 50; round++) {
            LocalDateTime now = LocalDateTime.now();
            EventEntity event = saveEvent();
            orderService.create(USER_ID, event.getEventId());
            Long orderId = pendingOrdersOf(event).getFirst().getId();

            // 요청 하나는 만료 처리, 나머지는 재주문
            ConcurrencyRunner.Result result = ConcurrencyRunner.run(8, i -> {
                if (i == 4) {
                    orderExpirationService.expire(orderId, now.plusHours(1));
                } else {
                    orderService.create(USER_ID, event.getEventId());
                }
            });

            // 데드락이면 CannotAcquireLockException 등 다른 예외가 섞인다.
            assertThat(result.failures().keySet()).as("round %d: %s", round, result).isSubsetOf("ALREADY_ORDERED");
            assertThat(orderRepository.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.EXPIRED);
            int active = pendingOrdersOf(event).size();
            assertThat(active).isLessThanOrEqualTo(1);
            assertThat(remainingStockOf(event)).isEqualTo(STOCK - active);
        }
    }

    private EventEntity saveEvent() {
        LocalDateTime now = LocalDateTime.now();
        return eventRepository.save(EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
    }

    private List<OrderEntity> pendingOrdersOf(EventEntity event) {
        return orderRepository.findByEventIdAndStatusOrderByCreatedAtAscIdAsc(event.getId(), OrderStatus.PENDING);
    }

    private int remainingStockOf(EventEntity event) {
        return eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
    }
}
