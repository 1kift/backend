package io.github.kift.server.api.order.concurrency.stage2;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.MySqlContainerTestSupport;
import io.github.kift.server.api.order.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2단계 ③: 조건부 UPDATE (WHERE remaining_stock >= q, ConditionalUpdateStockReserver).
 */
@TestPropertySource(properties = "kift.order.stock-strategy=conditional-update")
class ConditionalUpdateOrderConcurrencyTest extends MySqlContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(ConditionalUpdateOrderConcurrencyTest.class);

    private static final int STOCK = 5;
    private static final int REQUESTS = 100;

    @Autowired OrderService orderService;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    @AfterEach
    void cleanUp() {
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("조건부 UPDATE로 확인과 차감을 한 문장에 하면 재고 5개에 100명이 몰려도 주문은 5건이다")
    void no_oversell_with_conditional_update() throws InterruptedException {
        // given
        EventEntity event = saveOpenEvent();
        String eventId = event.getEventId();

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderService.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[ConditionalUpdate] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

        assertThat(orderCount).isEqualTo(STOCK);
        assertThat(remaining).isZero();
        assertThat(result.success()).isEqualTo(STOCK);
        assertThat(orderCount).isEqualTo(decreased);
    }

    private EventEntity saveOpenEvent() {
        LocalDateTime now = LocalDateTime.now();
        return eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
    }
}
