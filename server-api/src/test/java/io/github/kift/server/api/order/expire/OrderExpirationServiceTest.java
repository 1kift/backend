package io.github.kift.server.api.order.expire;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.MySqlContainerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "kift.order.expiration.enabled=false")
class OrderExpirationServiceTest extends MySqlContainerTestSupport {

    private static final int STOCK = 5;

    @Autowired OrderExpirationService orderExpirationService;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    @AfterEach
    void cleanUp() {
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("만료 시각이 지난 PENDING 주문은 EXPIRED가 되고 재고와 재고 버전이 되돌아간다")
    void expire_restores_stock() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = saveEventWithOneSold(now);
        OrderEntity order = saveOrder(event, now.minusMinutes(1), false);

        Optional<RestoredStock> restored = orderExpirationService.expire(order.getId(), now);

        assertThat(restored).contains(new RestoredStock(event.getEventId(), 1L, 1));
        assertThat(statusOf(order)).isEqualTo(OrderStatus.EXPIRED);
        EventEntity after = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(after.getRemainingStock()).isEqualTo(STOCK);
        assertThat(after.getStockVersion()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 주문을 두 번 만료시켜도 재고는 한 번만 되돌아간다")
    void expire_twice_restores_once() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = saveEventWithOneSold(now);
        OrderEntity order = saveOrder(event, now.minusMinutes(1), false);

        orderExpirationService.expire(order.getId(), now);
        Optional<RestoredStock> second = orderExpirationService.expire(order.getId(), now);

        assertThat(second).isEmpty();
        assertThat(remainingStockOf(event)).isEqualTo(STOCK);
    }

    @Test
    @DisplayName("PAID 주문과 아직 만료 시각 전인 주문은 바뀌지 않는다")
    void paid_or_not_yet_expired_orders_are_untouched() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = saveEventWithOneSold(now);
        OrderEntity paid = saveOrder(event, now.minusMinutes(1), true);
        OrderEntity notYet = saveOrder(2L, event, now.plusMinutes(1), false);

        assertThat(orderExpirationService.expire(paid.getId(), now)).isEmpty();
        assertThat(orderExpirationService.expire(notYet.getId(), now)).isEmpty();

        assertThat(statusOf(paid)).isEqualTo(OrderStatus.PAID);
        assertThat(statusOf(notYet)).isEqualTo(OrderStatus.PENDING);
        assertThat(remainingStockOf(event)).isEqualTo(STOCK - 1);
    }

    @Test
    @DisplayName("같은 주문을 동시에 여러 번 만료시켜도 재고는 한 번만 되돌아간다")
    void concurrent_expire_restores_once() throws InterruptedException {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = saveEventWithOneSold(now);
        OrderEntity order = saveOrder(event, now.minusMinutes(1), false);
        AtomicInteger restoredCount = new AtomicInteger();

        ConcurrencyRunner.Result result = ConcurrencyRunner.run(10, i -> {
            if (orderExpirationService.expire(order.getId(), now).isPresent()) {
                restoredCount.incrementAndGet();
            }
        });

        assertThat(result.failureCount()).isZero();
        assertThat(restoredCount).hasValue(1);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.EXPIRED);
        EventEntity after = eventRepository.findById(event.getId()).orElseThrow();
        assertThat(after.getRemainingStock()).isEqualTo(STOCK);
        assertThat(after.getStockVersion()).isEqualTo(1);
    }

    // 재고 5개 중 1개가 팔린 이벤트 (남은 재고 4)
    private EventEntity saveEventWithOneSold(LocalDateTime now) {
        EventEntity event = EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(10), now.plusHours(1));
        event.decreaseStock(1);
        return eventRepository.save(event);
    }

    private OrderEntity saveOrder(EventEntity event, LocalDateTime expiredAt, boolean paid) {
        return saveOrder(1L, event, expiredAt, paid);
    }

    // 같은 계정은 한 이벤트에 유효한 주문을 하나만 가질 수 있어서, 주문이 여러 개면 사용자를 나눈다.
    private OrderEntity saveOrder(Long userId, EventEntity event, LocalDateTime expiredAt, boolean paid) {
        OrderEntity order = OrderEntity.pending(userId, event.getId(), 1, 1_000, expiredAt);
        if (paid) {
            order.markPaid();
        }
        return orderRepository.save(order);
    }

    private OrderStatus statusOf(OrderEntity order) {
        return orderRepository.findById(order.getId()).orElseThrow().getStatus();
    }

    private int remainingStockOf(EventEntity event) {
        return eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
    }
}
