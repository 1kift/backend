package io.github.kift.server.api.order.concurrency.stage4;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.ConcurrencyRunner;
import io.github.kift.server.api.order.concurrency.support.RedisContainerTestSupport;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.facade.RedisLuaOrderFacade;
import io.github.kift.server.api.order.redis.RedisStockService;
import io.github.kift.server.api.order.service.OrderCreator;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 4단계 ②: Redis Lua 스크립트로 재고 확인과 차감을 한 번에 하고, 통과한 요청만 DB 트랜잭션에 보낸다.
 * DB 재고 차감은 조건부 UPDATE(conditional-update)다.
 */
@TestPropertySource(properties = {
        "kift.order.stock-strategy=conditional-update",
        "kift.order.entry=redis-lua"  // orderEntry(@Primary)가 사전 조회 뒤 RedisLuaOrderFacade에 위임한다
})
class RedisLuaOrderConcurrencyTest extends RedisContainerTestSupport {

    private static final Logger log = LoggerFactory.getLogger(RedisLuaOrderConcurrencyTest.class);

    private static final int STOCK = 5;
    private static final int REQUESTS = 100;

    @Autowired RedisLuaOrderFacade orderFacade;
    @Autowired OrderCreator orderEntry;
    @Autowired RedisStockService stockService;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    private String eventId;

    @BeforeEach
    void resetCounters() {
        orderFacade.resetCounters();
    }

    @AfterEach
    void cleanUp() {
        stockService.delete(eventId);
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("Redis Lua로 재고를 먼저 줄이면 재고 5개에 100명이 몰려도 주문은 5건이다")
    void no_oversell_with_redis_lua() throws InterruptedException {
        // given: 이벤트 생성 후 Redis에 재고 적재
        EventEntity event = saveEvent(LocalDateTime.now().minusMinutes(1));
        stockService.load(eventId);

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderFacade.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        int decreased = STOCK - remaining;
        Long redisStock = stockService.get(eventId);

        log.info("[RedisLua] {} | 주문 수={}, 남은 재고={}, 실제 차감={}, Redis 재고={}, 보상={}",
                result, orderCount, remaining, decreased, redisStock, orderFacade.restoreCount());

        assertThat(orderCount).isEqualTo(STOCK);
        assertThat(remaining).isZero();
        assertThat(result.success()).isEqualTo(STOCK);
        assertThat(orderCount).isEqualTo(decreased);
        assertThat(redisStock).isZero();
    }

    @Test
    @DisplayName("DB 트랜잭션이 실패하면 Redis 재고도 되돌린다")
    void restore_redis_stock_when_db_fails() throws InterruptedException {
        // given: 아직 시작 전인 이벤트 → Redis는 통과해도 DB에서 EVENT_NOT_OPEN으로 롤백된다
        EventEntity event = saveEvent(LocalDateTime.now().plusHours(1));
        stockService.load(eventId);

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS,
                i -> orderFacade.create((long) i + 1, eventId));

        // then
        long orderCount = orderRepository.count();
        int remaining = eventRepository.findById(event.getId()).orElseThrow().getRemainingStock();
        Long redisStock = stockService.get(eventId);

        log.info("[RedisLua 보상] {} | 주문 수={}, 남은 재고={}, Redis 재고={}, 보상={}",
                result, orderCount, remaining, redisStock, orderFacade.restoreCount());

        assertThat(result.success()).isZero();
        assertThat(orderCount).isZero();
        assertThat(remaining).isEqualTo(STOCK);
        assertThat(redisStock).isEqualTo(STOCK);
    }

    @Test
    @DisplayName("같은 계정이 동시에 여러 번 요청해도 주문은 1건이고 Redis와 DB 재고가 같다")
    void one_order_per_user_with_redis_lua() throws InterruptedException {
        EventEntity event = saveEvent(LocalDateTime.now().minusMinutes(1));
        stockService.load(eventId);

        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS, i -> orderFacade.create(1L, eventId));

        log.info("[RedisLua 같은 계정] {} | 보상={}", result, orderFacade.restoreCount());
        assertThat(result.success()).isEqualTo(1);
        assertThat(result.failures().keySet()).isSubsetOf("ALREADY_ORDERED", "OUT_OF_STOCK");
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRemainingStock()).isEqualTo(STOCK - 1);
        assertThat(stockService.get(eventId)).isEqualTo(STOCK - 1);
    }

    @Test
    @DisplayName("HTTP 진입점으로 들어오면 이미 주문한 계정의 재요청은 Redis 재고를 건드리지 않고 거절된다")
    void reorder_rejected_before_redis_through_entry() {
        EventEntity event = saveEvent(LocalDateTime.now().minusMinutes(1));
        stockService.load(eventId);
        orderEntry.create(1L, eventId);

        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> orderEntry.create(1L, eventId))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ALREADY_ORDERED));
        }

        // 사전 조회에서 걸렀으므로 Redis를 줄였다가 되돌리는 보상도 없다.
        assertThat(orderFacade.restoreCount()).isZero();
        assertThat(stockService.get(eventId)).isEqualTo(STOCK - 1);
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRemainingStock()).isEqualTo(STOCK - 1);
        assertThat(orderRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Redis에 재고를 적재하지 않으면 STOCK_NOT_LOADED로 실패하고 키를 만들지 않는다")
    void fail_when_stock_not_loaded() throws InterruptedException {
        // given: 적재하지 않음
        saveEvent(LocalDateTime.now().minusMinutes(1));

        // when
        ConcurrencyRunner.Result result = ConcurrencyRunner.run(10,
                i -> orderFacade.create((long) i + 1, eventId));

        // then
        assertThat(result.failures()).containsOnlyKeys("STOCK_NOT_LOADED");
        assertThat(orderRepository.count()).isZero();
        assertThat(stockService.exists(eventId)).isFalse();
    }

    private EventEntity saveEvent(LocalDateTime openAt) {
        EventEntity event = eventRepository.save(
                EventEntity.create(1L, 1_000, STOCK, openAt, openAt.plusHours(2)));
        eventId = event.getEventId();
        return event;
    }
}
