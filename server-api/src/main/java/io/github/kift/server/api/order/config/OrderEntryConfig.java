package io.github.kift.server.api.order.config;

import io.github.kift.server.api.order.facade.LettuceSpinLockOrderFacade;
import io.github.kift.server.api.order.facade.OptimisticRetryOrderFacade;
import io.github.kift.server.api.order.facade.RedisDecrOrderFacade;
import io.github.kift.server.api.order.facade.RedisLuaOrderFacade;
import io.github.kift.server.api.order.facade.RedissonLockOrderFacade;
import io.github.kift.server.api.order.facade.ReentrantLockOrderFacade;
import io.github.kift.server.api.order.facade.SynchronizedOrderFacade;
import io.github.kift.server.api.order.service.AlreadyOrderedChecker;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * HTTP 진입점(OrderController)이 쓸 주문 생성 구현을 kift.order.entry로 고른다. 기본값 service는 OrderService를 바로 쓴다.
 *
 * <p>부하 테스트에서 Facade 방식도 실제 HTTP 경로로 측정하려고 만들었다.
 * 이 값은 바깥 진입점만 고른다. OrderService 안의 DB 재고 차감 방식(kift.order.stock-strategy)은 따로 정하고,
 * 둘의 조합은 검증하지 않는다 (docs/order/benchmark-plan.md 3절 표를 따른다).
 *
 * <p>고른 빈을 그대로 반환하지 않고, 메서드 참조(target::create)로 만든 새 위임 객체를 반환한다.
 * 그대로 반환하면 같은 객체가 두 빈 이름(예: orderService, orderEntry)으로 등록되어
 * OrderService/Facade 타입 주입 후보가 늘고, 이미 프록시인 객체가 빈 후처리를 한 번 더 거친다.
 * 위임 객체는 OrderCreator 타입만 갖고 어노테이션도 없어서 그런 일이 없다. 트랜잭션은 위임받은 빈(프록시)에서 그대로 걸린다.
 *
 * <p>위임 객체는 위임하기 전에 AlreadyOrderedChecker로 이미 주문한 계정을 거른다. 모든 진입점에 공통이라 여기 둔다.
 * Facade나 OrderService를 직접 부르는 테스트는 이 확인을 거치지 않고, 유니크 제약만으로 막힌다.
 *
 * <p>OrderCreator 구현 빈이 여러 개라서 @Primary로 컨트롤러 주입 대상을 정한다.
 */
@Configuration
public class OrderEntryConfig {

    private static final Logger log = LoggerFactory.getLogger(OrderEntryConfig.class);

    @Bean
    @Primary
    public OrderCreator orderEntry(
            @Value("${kift.order.entry:service}") String entryValue,
            ApplicationContext context,
            AlreadyOrderedChecker alreadyOrderedChecker
    ) {
        Entry entry = Entry.of(entryValue);
        OrderCreator target = context.getBeanProvider(entry.type).getIfAvailable();
        if (target == null) {
            throw new IllegalStateException("kift.order.entry=" + entry.value + " 에는 "
                    + entry.requiredFlag + " 가 필요하다 (" + entry.type.getSimpleName() + " 빈이 없다)");
        }

        log.info("주문 진입점: kift.order.entry={} -> {}", entry.value, entry.type.getSimpleName());
        // 어떤 구현이든 락·Redis·DB 재고를 건드리기 전에 이미 주문한 계정을 먼저 거른다.
        // 사전 조회를 통과했다가 유니크 제약에 걸린 동시 요청은, 롤백이 끝난 뒤 기존 주문 정보를 붙여 다시 던진다.
        return (userId, eventId) -> {
            alreadyOrderedChecker.check(userId, eventId);
            try {
                return target.create(userId, eventId);
            } catch (RuntimeException e) {
                throw alreadyOrderedChecker.withExistingOrder(e, userId, eventId);
            }
        };
    }

    private enum Entry {
        SERVICE("service", OrderService.class, null),
        SYNCHRONIZED("synchronized", SynchronizedOrderFacade.class, null),
        REENTRANT_LOCK("reentrant-lock", ReentrantLockOrderFacade.class, null),
        OPTIMISTIC_RETRY("optimistic-retry", OptimisticRetryOrderFacade.class, null),
        LETTUCE("lettuce", LettuceSpinLockOrderFacade.class, "kift.order.redis-lock.enabled=true"),
        REDISSON("redisson", RedissonLockOrderFacade.class, "kift.order.redis-lock.enabled=true"),
        REDIS_DECR("redis-decr", RedisDecrOrderFacade.class, "kift.order.redis-stock.enabled=true"),
        REDIS_LUA("redis-lua", RedisLuaOrderFacade.class, "kift.order.redis-stock.enabled=true");

        private final String value;

        private final Class<? extends OrderCreator> type;

        private final String requiredFlag;

        Entry(String value, Class<? extends OrderCreator> type, String requiredFlag) {
            this.value = value;
            this.type = type;
            this.requiredFlag = requiredFlag;
        }

        static Entry of(String value) {
            return Arrays.stream(values())
                    .filter(e -> e.value.equals(value))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("알 수 없는 kift.order.entry=" + value
                            + " (가능한 값: " + Arrays.stream(values()).map(e -> e.value).collect(Collectors.joining(", ")) + ")"));
        }
    }
}
