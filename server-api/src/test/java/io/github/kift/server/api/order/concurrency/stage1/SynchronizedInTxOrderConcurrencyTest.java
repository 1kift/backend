package io.github.kift.server.api.order.concurrency.stage1;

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
 * 1단계 (실패 재현): @Transactional 안에서 synchronized를 건다 (SynchronizedStockReserver).
 * 락이 트랜잭션 커밋보다 먼저 풀려서 여전히 초과 판매가 생기는 것을 재현한다.
 */
@TestPropertySource(properties = "kift.order.stock-strategy=synchronized")
class SynchronizedInTxOrderConcurrencyTest extends MySqlContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(SynchronizedInTxOrderConcurrencyTest.class);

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
    @DisplayName("트랜잭션 안의 synchronized는 커밋 전에 락이 풀려서 재고보다 많은 주문이 생기거나 차감이 유실된다")
    void oversell_with_synchronized_inside_transaction() throws InterruptedException {
        // given
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
        String eventId = event.getEventId();

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderService.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[SyncInTx] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

        assertThat(orderCount).isEqualTo(result.success());
        assertThat(orderCount > STOCK || decreased != orderCount)
                .as("동시성 문제가 재현되지 않음: 주문 %d건, 차감 %d", orderCount, decreased)
                .isTrue();
    }
}
