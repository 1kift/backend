package io.github.kift.server.api.order.concurrency.stage3;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.RedisContainerTestSupport;
import io.github.kift.server.api.order.facade.RedissonLockOrderFacade;
import io.github.kift.server.api.order.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 3단계 ②: Redisson RLock (pub/sub 대기 + watchdog).
 * 서버 2대는 RedissonClient까지 따로 만든 Facade 2개로 모사한다.
 */
@TestPropertySource(properties = "kift.order.stock-strategy=no-lock")
class RedissonLockOrderConcurrencyTest extends RedisContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(RedissonLockOrderConcurrencyTest.class);

    private static final int STOCK = 5;
    private static final int REQUESTS = 100;

    @Autowired RedissonLockOrderFacade orderFacade;
    @Autowired OrderService orderService;
    @Autowired StringRedisTemplate redisTemplate;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    private String eventId;

    @AfterEach
    void cleanUp() {
        assertThat(redisTemplate.hasKey("order:lock:" + eventId)).as("락 키가 남아 있음").isFalse();
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("Redisson 락이 트랜잭션 바깥을 감싸면 재고 5개에 100명이 몰려도 주문은 5건이다")
    void no_oversell_with_redisson_lock() throws InterruptedException {
        // given
        EventEntity event = saveOpenEvent();

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderFacade.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;

        log.info("[Redisson] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

        assertThat(orderCount).isEqualTo(STOCK);
        assertThat(remaining).isZero();
        assertThat(result.success()).isEqualTo(STOCK);
        assertThat(orderCount).isEqualTo(decreased);
    }

    @Test
    @DisplayName("서버가 2대여도 Redis 락을 공유하므로 주문은 5건이다")
    void no_oversell_with_two_servers() throws InterruptedException {
        // given: RedissonClient까지 서버마다 따로 둔다 (Redis와 DB는 공유)
        RedissonClient client1 = newClient();
        RedissonClient client2 = newClient();
        try {
            RedissonLockOrderFacade server1 = new RedissonLockOrderFacade(orderService, client1, Duration.ofSeconds(5));
            RedissonLockOrderFacade server2 = new RedissonLockOrderFacade(orderService, client2, Duration.ofSeconds(5));
            EventEntity event = saveOpenEvent();

            // when: 요청을 두 서버에 번갈아 분배 (로드 밸런서 라운드 로빈)
            ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                    i -> (i % 2 == 0 ? server1 : server2).create((long) i + 1, eventId));

            // then
            long orderCount = orderRepository.count();
            int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
            int decreased = STOCK - remaining;

            log.info("[Redisson x2] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, orderCount, remaining, decreased);

            assertThat(orderCount).isEqualTo(STOCK);
            assertThat(remaining).isZero();
            assertThat(result.success()).isEqualTo(STOCK);
            assertThat(orderCount).isEqualTo(decreased);
        } finally {
            client1.shutdown();
            client2.shutdown();
        }
    }

    private static RedissonClient newClient() {
        Config config = new Config();
        config.useSingleServer().setAddress(redisAddress());
        return Redisson.create(config);
    }

    private EventEntity saveOpenEvent() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(1), now.plusHours(1)));
        eventId = event.getEventId();
        return event;
    }
}
