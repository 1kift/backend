package io.github.kift.server.api.order.expire;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.concurrency.support.RedisContainerTestSupport;
import io.github.kift.server.api.order.facade.RedisLuaOrderFacade;
import io.github.kift.server.api.order.redis.RedisStockService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 만료 스케줄러가 DB 커밋 뒤 Redis 재고도 되돌리는지 (4단계 Redis 재고).
 * 스케줄러 빈이 백그라운드에서 돌지 않게 끄고, 테스트에서 직접 만들어 한 번만 호출한다.
 */
@TestPropertySource(properties = "kift.order.expiration.enabled=false")
class OrderExpirationRedisTest extends RedisContainerTestSupport {

    private static final int STOCK = 5;

    @Autowired OrderExpirationService orderExpirationService;
    @Autowired ObjectProvider<RedisStockService> redisStockServiceProvider;
    @Autowired RedisStockService stockService;
    @Autowired RedisLuaOrderFacade orderFacade;
    @Autowired EventRepository eventRepository;
    @Autowired OrderRepository orderRepository;

    private OrderExpirationScheduler scheduler;
    private EventEntity event;
    private OrderEntity order;

    @BeforeEach
    void setUp() {
        scheduler = new OrderExpirationScheduler(orderRepository, orderExpirationService, redisStockServiceProvider);

        // 재고 5개 중 1개가 팔리고 결제 없이 만료 시각이 지난 주문
        LocalDateTime now = LocalDateTime.now();
        EventEntity created = EventEntity.create(1L, 1_000, STOCK, now.minusMinutes(10), now.plusHours(1));
        created.decreaseStock(1);
        event = eventRepository.save(created);
        order = orderRepository.save(OrderEntity.pending(1L, event.getId(), 1, 1_000, now.minusMinutes(1)));
    }

    @AfterEach
    void cleanUp() {
        stockService.delete(event.getEventId());
        orderRepository.deleteAllInBatch();
        eventRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("Redis에 재고가 적재돼 있으면 만료 시 Redis 재고도 되돌린다")
    void restores_redis_stock_when_loaded() {
        stockService.load(event.getEventId());   // DB 남은 재고 4를 Redis에 복사, 주문한 계정 1은 참여자로
        assertThat(stockService.isParticipant(event.getEventId(), 1L)).isTrue();

        scheduler.expireOverdueOrders();

        assertThat(stockService.get(event.getEventId())).isEqualTo((long) STOCK);
        assertThat(stockService.isParticipant(event.getEventId(), 1L)).as("만료되면 참여 자리도 반납한다").isFalse();
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRemainingStock()).isEqualTo(STOCK);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.EXPIRED);
    }

    @Test
    @DisplayName("만료된 계정은 Redis Lua 방식으로 같은 이벤트에 다시 주문할 수 있다")
    void can_reorder_through_redis_lua_after_expiration() {
        stockService.load(event.getEventId());
        scheduler.expireOverdueOrders();

        orderFacade.create(1L, event.getEventId());

        assertThat(stockService.get(event.getEventId())).isEqualTo(STOCK - 1L);
        assertThat(stockService.isParticipant(event.getEventId(), 1L)).isTrue();
        assertThat(orderRepository.findActiveOrder(1L, event.getEventId())).isPresent();
    }

    @Test
    @DisplayName("Redis에 재고가 적재되지 않았으면 키를 만들지 않고 DB 재고만 되돌린다")
    void does_not_create_key_when_not_loaded() {
        scheduler.expireOverdueOrders();

        assertThat(stockService.exists(event.getEventId())).isFalse();
        assertThat(eventRepository.findById(event.getId()).orElseThrow().getRemainingStock()).isEqualTo(STOCK);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.EXPIRED);
    }
}
