package io.github.kift.server.chat.moderation;

import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

public final class EvaluationRedis {
    private EvaluationRedis() {}

    public static LettuceConnectionFactory open(int port) {
        if (port == 6379 || port == 16379) {
            throw new IllegalArgumentException("기본 Redis 포트와 공용 개발 포트에서는 시험할 수 없습니다.");
        }
        var factory = new LettuceConnectionFactory("127.0.0.1", port);
        factory.afterPropertiesSet();
        try (var connection = factory.getConnection()) {
            if (!Long.valueOf(0L).equals(connection.serverCommands().dbSize())) {
                throw new IllegalStateException("빈 시험 전용 Redis가 필요합니다. 기존 데이터는 유지됩니다.");
            }
            return factory;
        } catch (RuntimeException e) {
            factory.destroy();
            throw e;
        }
    }
}
