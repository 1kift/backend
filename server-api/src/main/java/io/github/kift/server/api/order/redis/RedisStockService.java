package io.github.kift.server.api.order.redis;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 4단계: Redis에 둔 이벤트 재고(event:stock:{eventId})와 참여자 SET(event:participants:{eventId}).
 *
 * <p>재고의 원본은 DB다. 오픈 전에 load()로 DB 재고를 Redis에 복사(적재)해 두고,
 * 주문 요청은 Redis 재고를 먼저 원자적으로 줄여서 통과한 요청만 DB 트랜잭션에 보낸다.
 * 운영에서 load()를 언제 부를지(오픈 전 스케줄러, 관리자 기능 등)는 아직 정하지 않았다.
 *
 * <p>참여자 SET: 이 이벤트에 유효한 주문을 가진(또는 지금 주문 중인) 계정. Lua 방식(tryReserveByLua)은
 * 재고를 줄이기 전에 여기서 같은 계정을 걸러, 같은 계정의 동시 요청이 Redis 재고를 차지하지 못하게 한다.
 * 최종 보장은 여전히 DB 유니크 제약(uk_orders_user_active_event)이다 (docs/order/one-order-per-user.md 3-3).
 *
 * <p>스크립트 하나가 재고 키와 참여자 키를 함께 다룬다. Redis Cluster로 옮기면 두 키가 같은 슬롯에 있도록
 * 해시 태그(예: event:{eventId}:stock)로 이름을 바꿔야 한다. 지금은 단일 노드다.
 */
@Component
@ConditionalOnProperty(name = "kift.order.redis-stock.enabled", havingValue = "true")
@RequiredArgsConstructor
public class RedisStockService {

    static final String KEY_PREFIX = "event:stock:";
    static final String PARTICIPANTS_KEY_PREFIX = "event:participants:";

    /** Lua 결과: 키 없음 (적재 안 됨) */
    public static final long NOT_LOADED = -2;
    /** Lua 결과: 재고 부족 */
    public static final long NOT_ENOUGH = -1;
    /** Lua 결과: 이미 참여한 계정 */
    public static final long ALREADY_PARTICIPATED = -3;

    // 적재: 재고를 덮어쓰고 참여자 SET을 DB의 유효한 주문 기준으로 다시 채운다. 한 번에 바꿔서 중간 상태가 보이지 않는다.
    private static final DefaultRedisScript<Long> LOAD_SCRIPT = new DefaultRedisScript<>("""
            redis.call('set', KEYS[1], ARGV[1])
            redis.call('del', KEYS[2])
            for i = 2, #ARGV do
                redis.call('sadd', KEYS[2], ARGV[i])
            end
            return redis.call('scard', KEYS[2])
            """, Long.class);

    // 확인과 차감을 Redis 안에서 한 번에 한다. 통과하지 못하면 아무것도 바꾸지 않는다.
    // 참여자를 재고보다 먼저 본다: 이미 주문한 계정은 품절이어도 OUT_OF_STOCK이 아니라 ALREADY_ORDERED를 받는다.
    private static final DefaultRedisScript<Long> RESERVE_SCRIPT = new DefaultRedisScript<>("""
            local stock = redis.call('get', KEYS[1])
            if not stock then
                return -2
            end
            if redis.call('sismember', KEYS[2], ARGV[2]) == 1 then
                return -3
            end
            if tonumber(stock) < tonumber(ARGV[1]) then
                return -1
            end
            redis.call('sadd', KEYS[2], ARGV[2])
            return redis.call('decrby', KEYS[1], ARGV[1])
            """, Long.class);

    // 자리 반납: 참여자에서 빼고, 재고 키가 있을 때만 되돌린다.
    // 키가 없을 때 INCRBY하면 0에서 시작한 키가 새로 생겨 잘못된 재고가 된다.
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            redis.call('srem', KEYS[2], ARGV[2])
            if redis.call('exists', KEYS[1]) == 0 then
                return -2
            end
            return redis.call('incrby', KEYS[1], ARGV[1])
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final EventRepository eventRepository;
    private final OrderRepository orderRepository;

    /** DB의 남은 재고를 Redis에 복사하고(덮어쓰기), 참여자 SET을 DB의 유효한 주문 기준으로 다시 채운다. */
    public void load(String eventId) {
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.EVENT_NOT_FOUND));
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(event.getRemainingStock()));
        orderRepository.findUserIdsWithActiveOrder(event.getId()).forEach(userId -> args.add(String.valueOf(userId)));

        redisTemplate.execute(LOAD_SCRIPT, keys(eventId), args.toArray());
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

    /** INCRBY. 차감을 되돌릴 때 쓴다. 참여자 SET은 건드리지 않는다. */
    public long increment(String eventId, int quantity) {
        return redisTemplate.opsForValue().increment(key(eventId), quantity);
    }

    /**
     * 참여자가 아니고 재고가 있으면 재고를 줄이고 참여자로 넣는다.
     *
     * @return 남은 재고(0 이상), 또는 NOT_LOADED / ALREADY_PARTICIPATED / NOT_ENOUGH
     */
    public long tryReserveByLua(String eventId, Long userId, int quantity) {
        return redisTemplate.execute(RESERVE_SCRIPT, keys(eventId), String.valueOf(quantity), String.valueOf(userId));
    }

    /**
     * 참여 자리를 반납한다: 참여자에서 빼고 재고를 되돌린다. DB 트랜잭션이 실패했거나 주문이 만료됐을 때 쓴다.
     *
     * @return 늘어난 재고, 또는 재고가 적재되지 않았으면 NOT_LOADED (참여자는 그래도 뺀다)
     */
    public long release(String eventId, Long userId, int quantity) {
        return redisTemplate.execute(RELEASE_SCRIPT, keys(eventId), String.valueOf(quantity), String.valueOf(userId));
    }

    public boolean isParticipant(String eventId, Long userId) {
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(participantsKey(eventId), String.valueOf(userId)));
    }

    /** 참여자 수. SET이 없으면 0 */
    public long participantCount(String eventId) {
        Long size = redisTemplate.opsForSet().size(participantsKey(eventId));
        return size == null ? 0 : size;
    }

    public void delete(String eventId) {
        redisTemplate.delete(keys(eventId));
    }

    private static String key(String eventId) {
        return KEY_PREFIX + eventId;
    }

    private static String participantsKey(String eventId) {
        return PARTICIPANTS_KEY_PREFIX + eventId;
    }

    private static List<String> keys(String eventId) {
        return List.of(key(eventId), participantsKey(eventId));
    }
}
