package io.github.kift.server.chat.message.redis;

import io.github.kift.server.chat.IsolatedChatServices;
import io.github.kift.server.chat.config.ChatRateLimitProperties;
import io.github.kift.server.chat.exception.ChatStorageException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static io.github.kift.server.chat.message.redis.ChatRateLimiter.Decision.ALLOWED;
import static io.github.kift.server.chat.message.redis.ChatRateLimiter.Decision.BLOCKED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@EnabledIfEnvironmentVariable(named = "KIFT_TEST_REDIS_PORT", matches = "(?!6379$)\\d+")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_INSTANCE", matches = "[a-f0-9]{32}")
class ChatRateLimiterRedisIntegrationTest {

    private LettuceConnectionFactory firstFactory;
    private LettuceConnectionFactory secondFactory;
    private StringRedisTemplate firstRedis;
    private StringRedisTemplate secondRedis;

    @BeforeEach
    void connect() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration("127.0.0.1",
                Integer.parseInt(System.getenv("KIFT_TEST_REDIS_PORT")));
        configuration.setDatabase(13);
        firstFactory = new LettuceConnectionFactory(configuration);
        secondFactory = new LettuceConnectionFactory(configuration);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        firstRedis = new StringRedisTemplate(firstFactory);
        secondRedis = new StringRedisTemplate(secondFactory);
        IsolatedChatServices.verifyRedis(firstRedis);
    }

    @AfterEach
    void disconnect() {
        firstFactory.destroy();
        secondFactory.destroy();
    }

    @Test
    void 처음_열_건은_허용하고_열한_번째_차단은_다른_회원에_영향을_주지_않는다() {
        ChatRateLimiter limiter = new ChatRateLimiter(firstRedis, bind("5s", "10"));
        Long userId = userId();
        for (int attempt = 1; attempt <= 10; attempt++) {
            assertThat(check(limiter, userId)).isEqualTo(ALLOWED);
        }
        assertThat(check(limiter, userId)).isEqualTo(BLOCKED);
        assertThat(check(limiter, userId())).isEqualTo(ALLOWED);
        assertThat(firstRedis.opsForZSet().size(key(userId))).isEqualTo(10);
    }

    @Test
    void 둘의_Redis_연결에서_동시에_요청해도_같은_사용자는_열_건만_허용한다() throws Exception {
        ChatRateLimitProperties config = bind("5s", "10");
        ChatRateLimiter first = new ChatRateLimiter(firstRedis, config);
        ChatRateLimiter second = new ChatRateLimiter(secondRedis, config);
        Long userId = userId();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ChatRateLimiter.Decision>> results = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                ChatRateLimiter instance = i % 2 == 0 ? first : second;
                results.add(executor.submit(() -> {
                    start.await();
                    return check(instance, userId);
                }));
            }
            start.countDown();
            int allowed = 0;
            for (var result : results) {
                if (result.get(5, TimeUnit.SECONDS) == ALLOWED) {
                    allowed++;
                }
            }
            assertThat(allowed).isEqualTo(10);
        }
        assertThat(secondRedis.opsForZSet().size(key(userId))).isEqualTo(10);
    }

    @Test
    void 오초가_되기_일밀리초_전에는_포함되고_정확히_오초가_되면_제외된다() throws IOException {
        String productionScript = new ClassPathResource("redis/chat-rate-limit.lua")
                .getContentAsString(StandardCharsets.UTF_8);
        // Pin only TIME for an exact 1 ms comparison. The actual script still mutates a real Redis sorted set.
        String fixedTime = """
                local realRedis = redis
                local redis = {call = function(command, ...)
                    if command == 'TIME' then return {ARGV[4], ARGV[5]} end
                    return realRedis.call(command, ...)
                end}
                """;
        var script = new DefaultRedisScript<>(fixedTime + productionScript, Long.class);
        String key = key(userId());
        String[] offsets = {"0", "1000", "2000", "3000", "4000", "5000", "6000", "7000", "8000", "9000"};
        for (String offset : offsets) {
            assertThat(firstRedis.execute(script, List.of(key), "5000", "10", offset, "100", offset)).isEqualTo(1L);
        }
        assertThat(firstRedis.execute(script, List.of(key), "5000", "10", "before", "104", "999000")).isZero();
        assertThat(firstRedis.execute(script, List.of(key), "5000", "10", "boundary", "105", "0")).isEqualTo(1L);
        assertThat(firstRedis.opsForZSet().score(key, "0")).isNull();
        assertThat(firstRedis.opsForZSet().score(key, "1000")).isNotNull();
    }

    @Test
    void 설정_변경을_적용하고_키가_만료되면_다시_쓸_수_있다() {
        ChatRateLimiter limiter = new ChatRateLimiter(firstRedis, bind("1200ms", "2"));
        Long userId = userId();
        assertThat(check(limiter, userId)).isEqualTo(ALLOWED);
        assertThat(check(limiter, userId)).isEqualTo(ALLOWED);
        assertThat(check(limiter, userId)).isEqualTo(BLOCKED);
        assertThat(firstRedis.getExpire(key(userId), TimeUnit.MILLISECONDS)).isBetween(1L, 1_200L);
        await().atMost(Duration.ofSeconds(4)).until(() -> !firstRedis.hasKey(key(userId)));
        assertThat(check(limiter, userId)).isEqualTo(ALLOWED);
    }

    @Test
    void Redis_스크립트_오류를_허용_결과로_해석하지_않는다() {
        Long userId = userId();
        firstRedis.opsForValue().set(key(userId), "wrong-type", Duration.ofSeconds(5));
        ChatRateLimiter limiter = new ChatRateLimiter(firstRedis, bind("5s", "10"));
        assertThatThrownBy(() -> check(limiter, userId)).isInstanceOf(ChatStorageException.class);
    }

    private static ChatRateLimiter.Decision check(ChatRateLimiter limiter, Long userId) {
        return limiter.check(userId, UUID.randomUUID().toString());
    }

    private static Long userId() {
        return UUID.randomUUID().getLeastSignificantBits() & Long.MAX_VALUE;
    }

    private static String key(Long userId) {
        return "chat:rate-limit:" + userId;
    }

    private static ChatRateLimitProperties bind(String window, String maxMessages) {
        return new Binder(new MapConfigurationPropertySource(Map.of(
                "chat.rate-limit.window", window, "chat.rate-limit.max-messages", maxMessages)))
                .bind("chat.rate-limit", Bindable.of(ChatRateLimitProperties.class)).get();
    }
}
