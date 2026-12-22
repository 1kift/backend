package io.github.kift.server.api.order.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 3단계 Redis 분산 락용 RedissonClient.
 *
 * <p>Redisson은 빈을 만들 때 바로 Redis에 연결한다. 그래서 kift.order.redis-lock.enabled=true일 때만 만든다.
 * 조건이 없으면 Redis 없이 띄우는 로컬 실행이나 다른 테스트 컨텍스트가 시작되지 않는다.
 *
 * <p>Spring Boot starter(redisson-spring-boot-starter)는 Spring Data 버전별 모듈에 묶여 있어서,
 * core만 쓰고 spring.data.redis.host/port로 직접 설정한다.
 */
@Configuration
@ConditionalOnProperty(name = "kift.order.redis-lock.enabled", havingValue = "true")
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(
            @Value("${spring.data.redis.host}") String host,
            @Value("${spring.data.redis.port}") int port
    ) {
        Config config = new Config();
        config.useSingleServer().setAddress("redis://" + host + ":" + port);
        return Redisson.create(config);
    }
}
