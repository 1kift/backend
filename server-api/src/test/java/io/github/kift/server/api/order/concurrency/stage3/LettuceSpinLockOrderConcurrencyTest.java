package io.github.kift.server.api.order.concurrency.stage3;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.RedisContainerTestSupport;
import io.github.kift.server.api.order.facade.LettuceSpinLockOrderFacade;
import io.github.kift.server.api.order.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 3단계 ①: Lettuce 스핀 락 (SET NX PX + 토큰 확인 해제).
 * 락이 Redis에 있으므로 서버 2대(Facade 2개)여도 재고만큼만 주문이 생긴다.
 */
@TestPropertySource(properties = "kift.order.stock-strategy=no-lock")
class LettuceSpinLockOrderConcurrencyTest extends RedisContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(LettuceSpinLockOrderConcurrencyTest.class);

    private static final int STOCK = 5;
    private static final int REQUESTS = 100;

    @Autowired LettuceSpinLockOrderFacade orderFacade;
    @Autowired OrderService orderService;
    @Autowired StringRedisTemplate redisTemplate;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    private String eventId;

    @BeforeEach
    void resetAttemptCount() {
        orderFacade.resetAttemptCount();
    }

    @AfterEach
    void cleanUp() {
        assertThat(redisTemplate.hasKey("order:lock:" + eventId)).as("락 키가 남아 있음").isFalse();
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("Lettuce 스핀 락이 트랜잭션 바깥을 감싸면 재고 5개에 100명이 몰려도 주문은 5건이다")
    void no_oversell_with_lettuce_spin_lock() throws InterruptedException {
        // given
        EventEntity event = saveOpenEvent();

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderFacade.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[Lettuce] {} | 주문 수={}, 남은 재고={}, 실제 차감={}, SET NX 시도={}",
                result, orderCount, remaining, decreased, orderFacade.attemptCount());

        assertThat(orderCount).isEqualTo(STOCK);
        assertThat(remaining).isZero();
        assertThat(result.success()).isEqualTo(STOCK);
        assertThat(orderCount).isEqualTo(decreased);
    }

    @Test
    @DisplayName("서버가 2대여도 Redis 락을 공유하므로 주문은 5건이다")
    void no_oversell_with_two_servers() throws InterruptedException {
        // given: Facade 2개 = 서버 2대 (Redis와 DB는 공유)
        LettuceSpinLockOrderFacade server1 = newServer();
        LettuceSpinLockOrderFacade server2 = newServer();
        EventEntity event = saveOpenEvent();

        // when: 요청을 두 서버에 번갈아 분배 (로드 밸런서 라운드 로빈)
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> (i % 2 == 0 ? server1 : server2).create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[Lettuce x2] {} | 주문 수={}, 남은 재고={}, 실제 차감={}, SET NX 시도={}",
                result, orderCount, remaining, decreased, server1.attemptCount() + server2.attemptCount());

        assertThat(orderCount).isEqualTo(STOCK);
        assertThat(remaining).isZero();
        assertThat(result.success()).isEqualTo(STOCK);
        assertThat(orderCount).isEqualTo(decreased);
    }

    private LettuceSpinLockOrderFacade newServer() {
        return new LettuceSpinLockOrderFacade(orderService, redisTemplate,
                Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMillis(20));
    }

    private EventEntity saveOpenEvent() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
        eventId = event.getEventId();
        return event;
    }
}
