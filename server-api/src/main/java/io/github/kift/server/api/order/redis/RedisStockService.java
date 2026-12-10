package io.github.kift.server.api.order.redis;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 4단계: Redis에 둔 이벤트 재고 (event:stock:{eventId}).
 *
 * <p>재고의 원본은 DB다. 오픈 전에 load()로 DB 재고를 Redis에 복사(적재)해 두고,
 * 주문 요청은 Redis 재고를 먼저 원자적으로 줄여서 통과한 요청만 DB 트랜잭션에 보낸다.
 * 운영에서 load()를 언제 부를지(오픈 전 스케줄러, 관리자 기능 등)는 아직 정하지 않았다.
 */
@Component
@ConditionalOnProperty(name = "kift.order.redis-stock.enabled", havingValue = "true")
@RequiredArgsConstructor
public class RedisStockService {

    static final String KEY_PREFIX = "event:stock:";

    /** Lua 결과: 키 없음 (적재 안 됨) */
    public static final long NOT_LOADED = -2;
    /** Lua 결과: 재고 부족 */
    public static final long NOT_ENOUGH = -1;

    // 확인과 차감을 Redis 안에서 한 번에 한다. 재고가 부족하면 아무것도 바꾸지 않는다.
    private static final DefaultRedisScript<Long> DECREASE_SCRIPT = new DefaultRedisScript<>("""
            local stock = redis.call('get', KEYS[1])
            if not stock then
                return -2
            end
            if tonumber(stock) < tonumber(ARGV[1]) then
                return -1
            end
            return redis.call('decrby', KEYS[1], ARGV[1])
            """, Long.class);

    // 키가 있을 때만 되돌린다. 키가 없을 때 INCRBY하면 0에서 시작한 키가 새로 생겨 잘못된 재고가 된다.
    private static final DefaultRedisScript<Long> INCREASE_IF_LOADED_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('exists', KEYS[1]) == 0 then
                return -2
            end
            return redis.call('incrby', KEYS[1], ARGV[1])
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final EventRepository eventRepository;

    /** DB의 남은 재고를 Redis에 복사한다 (덮어쓰기). */
    public void load(String eventId) {
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.EVENT_NOT_FOUND));
        redisTemplate.opsForValue().set(key(eventId), String.valueOf(event.getRemainingStock()));
    }

    public boolean exists(String eventId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key(eventId)));
    }

    /** 적재되지 않았으면 null */
    public Long get(String eventId) {
        String value = redisTemplate.opsForValue().get(key(eventId));
        return value == null ? null : Long.valueOf(value);
    }

    /** DECRBY. 키가 없으면 Redis가 0으로 보고 음수를 만든다. */
    public long decrement(String eventId, int quantity) {
        return redisTemplate.opsForValue().decrement(key(eventId), quantity);
    }

    /** INCRBY. 차감을 되돌릴 때 쓴다. */
    public long increment(String eventId, int quantity) {
        return redisTemplate.opsForValue().increment(key(eventId), quantity);
    }

    /** 남은 재고(0 이상), 또는 NOT_LOADED / NOT_ENOUGH */
    public long tryDecreaseByLua(String eventId, int quantity) {
        return redisTemplate.execute(DECREASE_SCRIPT, List.of(key(eventId)), String.valueOf(quantity));
    }

    /** 적재된 재고에만 INCRBY. 늘어난 재고, 또는 NOT_LOADED. 만료된 주문의 재고를 되돌릴 때 쓴다. */
    public long incrementIfLoaded(String eventId, int quantity) {
        return redisTemplate.execute(INCREASE_IF_LOADED_SCRIPT, List.of(key(eventId)), String.valueOf(quantity));
    }

    public void delete(String eventId) {
        redisTemplate.delete(key(eventId));
    }

    private static String key(String eventId) {
        return KEY_PREFIX + eventId;
    }
}
