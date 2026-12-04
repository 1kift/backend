package io.github.kift.server.chat.message.redis;

import io.github.kift.server.chat.config.ChatRateLimitProperties;
import io.github.kift.server.chat.exception.ChatStorageException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ChatRateLimiter {

    private static final String KEY_PREFIX = "chat:rate-limit:";
    private static final DefaultRedisScript<Long> CHECK = new DefaultRedisScript<>();

    static {
        CHECK.setLocation(new ClassPathResource("redis/chat-rate-limit.lua"));
        CHECK.setResultType(Long.class);
    }

    private final StringRedisTemplate redis;
    private final ChatRateLimitProperties properties;

    public Decision check(Long userId, String attemptId) {
        Long result;
        try {
            result = redis.execute(CHECK, List.of(KEY_PREFIX + userId),
                    Long.toString(properties.window().toMillis()), Integer.toString(properties.maxMessages()), attemptId);
        } catch (DataAccessException e) {
            throw new ChatStorageException("채팅 전송 제한을 확인할 수 없습니다.", e);
        }
        if (Long.valueOf(1).equals(result)) {
            return Decision.ALLOWED;
        }
        if (Long.valueOf(0).equals(result)) {
            return Decision.BLOCKED;
        }
        throw new ChatStorageException("채팅 전송 제한 결과를 확인할 수 없습니다.", null);
    }

    public enum Decision {
        ALLOWED,
        BLOCKED
    }
}
