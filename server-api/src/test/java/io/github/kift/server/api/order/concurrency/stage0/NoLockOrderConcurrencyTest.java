package io.github.kift.server.api.order.concurrency.stage0;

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
 * 0단계: 동시성 처리 없는 재고 선점(NoLockStockReserver)으로 초과 판매를 재현한다.
 *
 * <p>테스트 메서드에 @Transactional을 붙이지 않는다. 붙이면 테스트 트랜잭션이 커밋되지 않아
 * 다른 스레드가 이벤트를 못 보고, 각 요청이 자기 트랜잭션에서 돈다는 전제도 깨진다.
 */
@TestPropertySource(properties = "kift.order.stock-strategy=no-lock")
class NoLockOrderConcurrencyTest extends MySqlContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(NoLockOrderConcurrencyTest.class);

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
    @DisplayName("락이 없어도 같은 계정의 동시 요청은 유니크 제약이 막아 주문이 1건이다")
    void one_order_per_user_without_lock() throws InterruptedException {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));

        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderService.create(1L, event.getEventId()));

        log.info("[NoLock 같은 계정] {}", result);
        assertThat(result.success()).isEqualTo(1);
        assertThat(result.failures()).containsOnlyKeys("ALREADY_ORDERED");
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRemainingStock()).isEqualTo(STOCK - 1);
    }

    @Test
    @DisplayName("재고 5개에 100명이 동시에 구매하면, 락이 없어서 재고보다 많은 주문이 생기거나 차감이 유실된다")
    void oversell_without_lock() throws InterruptedException {
        // given: 이미 시작한 이벤트, 재고 5개
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
        String eventId = event.getEventId();

        // when: 100명이 동시에 구매하기
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderService.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[NoLock] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

        assertThat(orderCount).isEqualTo(result.success());
        // 정상이라면 orderCount == 5 && decreased == orderCount 이어야 한다.
        // 락이 없으면 초과 판매(orderCount > 5) 또는 갱신 유실(decreased != orderCount)이 생긴다.
        assertThat(orderCount > STOCK || decreased != orderCount)
                .as("동시성 문제가 재현되지 않음: 주문 %d건, 차감 %d", orderCount, decreased)
                .isTrue();
    }
}
