package io.github.kift.server.api.order.concurrency.stage1;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.MySqlContainerTestSupport;
import io.github.kift.server.api.order.facade.SynchronizedOrderFacade;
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
 * 1단계: Facade에서 synchronized로 트랜잭션 전체를 감싸면 재고만큼만 주문이 생긴다.
 */
@TestPropertySource(properties = "kift.order.stock-strategy=no-lock")
class SynchronizedFacadeOrderConcurrencyTest extends MySqlContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(SynchronizedFacadeOrderConcurrencyTest.class);

    private static final int STOCK = 5;
    private static final int REQUESTS = 100;

    @Autowired SynchronizedOrderFacade orderFacade;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    @AfterEach
    void cleanUp() {
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("synchronized가 트랜잭션 바깥을 감싸면 재고 5개에 100명이 몰려도 주문은 5건이다")
    void no_oversell_with_synchronized_facade() throws InterruptedException {
        // given
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
        String eventId = event.getEventId();

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderFacade.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[SyncFacade] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

        assertThat(orderCount).isEqualTo(STOCK);
        assertThat(remaining).isZero();
        assertThat(result.success()).isEqualTo(STOCK);
        assertThat(orderCount).isEqualTo(decreased);
    }
}
