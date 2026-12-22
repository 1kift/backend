package io.github.kift.server.api.order.concurrency.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * MySQL에 Redis까지 띄우는 베이스 클래스 (3단계 Redis 분산 락, 4단계 Redis 원자 연산).
 *
 * <p>Redis 컨테이너도 static으로 한 번만 띄워 하위 테스트 클래스가 공유한다.
 * server-chat의 compose.yaml과 같은 이미지(redis:7.4)를 쓴다.
 * Redis 락·재고 빈은 kift.order.redis-lock.enabled, kift.order.redis-stock.enabled가 true일 때만 만들어지므로 여기서 켠다.
 */
public abstract class RedisContainerTestSupport extends MySqlContainerTestSupport {

    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4")
            .withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("kift.order.redis-lock.enabled", () -> "true");
        registry.add("kift.order.redis-stock.enabled", () -> "true");
    }

    protected static String redisAddress() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }
}
