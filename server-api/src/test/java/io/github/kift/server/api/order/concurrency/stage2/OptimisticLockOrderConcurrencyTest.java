package io.github.kift.server.api.order.concurrency.stage2;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.MySqlContainerTestSupport;
import io.github.kift.server.api.order.facade.OptimisticRetryOrderFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2단계 ②: 낙관적 락 (stockVersion 버전 검사 UPDATE, OptimisticLockStockReserver)
 * + 트랜잭션 밖 재시도 (OptimisticRetryOrderFacade, 최대 50회, 10ms 대기).
 */
@TestPropertySource(properties = "kift.order.stock-strategy=optimistic")
class OptimisticLockOrderConcurrencyTest extends MySqlContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(OptimisticLockOrderConcurrencyTest.class);

    private static final int STOCK = 5;
    private static final int REQUESTS = 100;

    @Autowired OptimisticRetryOrderFacade orderFacade;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    @BeforeEach
    void resetRetryCount() {
        orderFacade.resetRetryCount();
    }

    @AfterEach
    void cleanUp() {
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("낙관적 락 + 재시도면 재고 5개에 100명이 몰려도 주문은 5건이다")
    void no_oversell_with_optimistic_lock() throws InterruptedException {
        // given
        EventEntity event = saveOpenEvent();
        String eventId = event.getEventId();

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderFacade.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[Optimistic] {} | 주문 수={}, 남은 재고={}, 실제 차감={}, 재시도={}",
                result, orderCount, remaining, decreased, orderFacade.retryCount());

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
