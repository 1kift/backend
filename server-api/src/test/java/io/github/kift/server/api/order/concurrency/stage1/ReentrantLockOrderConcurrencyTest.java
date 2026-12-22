package io.github.kift.server.api.order.concurrency.stage1;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.MySqlContainerTestSupport;
import io.github.kift.server.api.order.facade.ReentrantLockOrderFacade;
import io.github.kift.server.api.order.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 1단계 개선: 이벤트별 ReentrantLock + tryLock 타임아웃.
 * 서버 1대면 정상이지만, 서버 2대(락 맵이 따로인 Facade 2개)면 다시 깨지는 것을 재현한다.
 */
@TestPropertySource(properties = "kift.order.stock-strategy=no-lock")
class ReentrantLockOrderConcurrencyTest extends MySqlContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(ReentrantLockOrderConcurrencyTest.class);

    private static final int STOCK = 5;
    private static final int REQUESTS = 100;

    @Autowired ReentrantLockOrderFacade orderFacade;
    @Autowired OrderService orderService;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    @AfterEach
    void cleanUp() {
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("이벤트별 ReentrantLock이 트랜잭션 바깥을 감싸면 재고 5개에 100명이 몰려도 주문은 5건이다")
    void no_oversell_with_reentrant_lock_facade() throws InterruptedException {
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

        log.info("[ReentrantLock] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

        assertThat(orderCount).isEqualTo(STOCK);
        assertThat(remaining).isZero();
        assertThat(result.success()).isEqualTo(STOCK);
        assertThat(orderCount).isEqualTo(decreased);
    }

    @Test
    @DisplayName("서버가 2대면 JVM 락이 서로를 모르기 때문에 재고보다 많은 주문이 생기거나 차감이 유실된다")
    void oversell_with_two_servers() throws InterruptedException {
        // given: 락 맵이 따로인 Facade 2개 = 서버 2대 (DB는 공유)
        ReentrantLockOrderFacade server1 = new ReentrantLockOrderFacade(orderService, Duration.ofSeconds(5));
        ReentrantLockOrderFacade server2 = new ReentrantLockOrderFacade(orderService, Duration.ofSeconds(5));
        EventEntity event = saveOpenEvent();
        String eventId = event.getEventId();

        // when: 요청을 두 서버에 번갈아 분배 (로드 밸런서 라운드 로빈)
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> (i % 2 == 0 ? server1 : server2).create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[ReentrantLock x2] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

        assertThat(orderCount).isEqualTo(result.success());
        assertThat(orderCount > STOCK || decreased != orderCount)
                .as("동시성 문제가 재현되지 않음: 주문 %d건, 차감 %d", orderCount, decreased)
                .isTrue();
    }

    private EventEntity saveOpenEvent() {
        LocalDateTime now = LocalDateTime.now();
        return eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
    }
}
