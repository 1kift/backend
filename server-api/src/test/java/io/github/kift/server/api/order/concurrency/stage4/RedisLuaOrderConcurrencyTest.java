package io.github.kift.server.api.order.concurrency.stage4;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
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
        assertThat(stockService.participantCount(eventId)).isEqualTo(STOCK);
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
        assertThat(stockService.participantCount(eventId)).as("보상하면 참여 자리도 반납한다").isZero();
    }

    @Test
    @DisplayName("같은 계정이 동시에 여러 번 요청하면 첫 요청만 재고를 줄이고, 나머지는 재고를 건드리지 않고 ALREADY_ORDERED다")
    void one_order_per_user_with_redis_lua() throws InterruptedException {
        EventEntity event = saveEvent(LocalDateTime.now().minusMinutes(1));
        stockService.load(eventId);

        ConcurrencyRunner.Result result = ConcurrencyRunner.run(REQUESTS, i -> orderFacade.create(1L, eventId));

        log.info("[RedisLua 같은 계정] {} | 보상={}", result, orderFacade.restoreCount());
        assertThat(result.success()).isEqualTo(1);
        // 참여자 SET이 없을 때는 중복 요청이 보상 전까지 재고를 차지해 OUT_OF_STOCK이 섞였다 (재고 4개 남았는데 95건).
        assertThat(result.failures()).containsOnlyKeys("ALREADY_ORDERED");
        assertThat(orderFacade.restoreCount()).as("Redis에서 걸렀으므로 DB에 가서 보상할 일이 없다").isZero();
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRemainingStock()).isEqualTo(STOCK - 1);
        assertThat(stockService.get(eventId)).isEqualTo(STOCK - 1);
        assertThat(stockService.isParticipant(eventId, 1L)).isTrue();
    }

    @Test
    @DisplayName("이미 참여한 계정은 품절이어도 OUT_OF_STOCK이 아니라 ALREADY_ORDERED를 받는다")
    void already_participated_wins_over_out_of_stock() {
        saveEvent(LocalDateTime.now().minusMinutes(1));
        stockService.load(eventId);
        for (long userId = 1; userId <= STOCK; userId++) {
            orderFacade.create(userId, eventId);
        }
        assertThat(stockService.get(eventId)).isZero();

        assertThatThrownBy(() -> orderFacade.create(1L, eventId))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ALREADY_ORDERED));
        assertThatThrownBy(() -> orderFacade.create(STOCK + 1L, eventId))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.OUT_OF_STOCK));
    }

    @Test
    @DisplayName("적재하면 참여자 SET을 DB의 유효한 주문 기준으로 다시 채운다")
    void load_rebuilds_participants_from_db() {
        EventEntity event = saveEvent(LocalDateTime.now().minusMinutes(1));
        LocalDateTime later = LocalDateTime.now().plusMinutes(1);
        orderRepository.save(OrderEntity.pending(7L, event.getId(), 1, 1_000, later));   // 유효한 주문
        OrderEntity expired = OrderEntity.pending(8L, event.getId(), 1, 1_000, later);
        expired.expire();
        orderRepository.save(expired);                                                   // 만료된 주문

        stockService.load(eventId);

        assertThat(stockService.isParticipant(eventId, 7L)).isTrue();
        assertThat(stockService.isParticipant(eventId, 8L)).isFalse();
        assertThat(stockService.participantCount(eventId)).isEqualTo(1);
    }

    @Test
    @DisplayName("참여자 SET이 DB와 어긋나 DB가 ALREADY_ORDERED로 거절하면, 재고만 되돌리고 참여자로 남겨 다음 요청은 Redis에서 막는다")
    void heals_participants_when_db_says_already_ordered() {
        EventEntity event = saveEvent(LocalDateTime.now().minusMinutes(1));
        stockService.load(eventId);
        // 적재 뒤 DB에만 생긴 유효한 주문 (Redis 참여자 SET에는 없다)
        orderRepository.save(OrderEntity.pending(1L, event.getId(), 1, 1_000, LocalDateTime.now().plusMinutes(1)));

        assertThatThrownBy(() -> orderFacade.create(1L, eventId))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ALREADY_ORDERED));
        assertThat(orderFacade.restoreCount()).isEqualTo(1);
        assertThat(stockService.get(eventId)).isEqualTo(STOCK);
        assertThat(stockService.isParticipant(eventId, 1L)).isTrue();

        // 이번에는 Redis에서 바로 걸려 DB에 가지 않는다 (보상 횟수 그대로)
        assertThatThrownBy(() -> orderFacade.create(1L, eventId))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ALREADY_ORDERED));
        assertThat(orderFacade.restoreCount()).isEqualTo(1);
        assertThat(stockService.get(eventId)).isEqualTo(STOCK);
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
