package io.github.kift.server.chat;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

public final class IsolatedChatServices {

    private IsolatedChatServices() {}

    public static void verifyRedis(StringRedisTemplate redis) {
        String expected = System.getenv("KIFT_TEST_INSTANCE");
        if (expected == null || !expected.matches("[a-f0-9]{32}")
                || !expected.equals(redis.opsForValue().get("kift:test:instance"))) {
            throw new IllegalStateException("Run integration tests using server-chat/src/test/run-isolated.ps1");
        }
    }

    public static void verifyMySql(DataSource dataSource) {
        String expected = System.getenv("KIFT_TEST_INSTANCE");
        if (expected == null || !expected.matches("[a-f0-9]{32}") || !expected.equals(
                new JdbcTemplate(dataSource).queryForObject("SELECT id FROM kift_test_instance", String.class))) {
            throw new IllegalStateException("Run integration tests using server-chat/src/test/run-isolated.ps1");
        }
    }
}
