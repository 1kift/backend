package io.github.kift.server.chat.moderation.redis;

import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.chat.message.dto.ChatMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 판별할 채팅을 모아 두는 Redis Stream (docs/chat/04-connect.md ③④).
 * Stream 명령은 이 클래스에만 둔다. 나중에 Kafka로 바꾸면 이 클래스만 바뀐다.
 */
@Slf4j
@Component
public class ModerationStream {

    public static final String KEY = "chat:moderation";
    public static final String GROUP = "chat-moderation";
    private static final long MAX_LENGTH = 100_000;   // 초당 500개면 약 3분 치
    private static final String CHAT_ID = "chatId";
    private static final String CONTENT = "content";

    private final StringRedisTemplate redis;
    private final boolean enabled;

    public ModerationStream(StringRedisTemplate redis, @Value("${chat.moderation.enabled:false}") boolean enabled) {
        this.redis = redis;
        this.enabled = enabled;
    }

    /** 판별할 채팅을 넣는다. 이미 모두에게 보낸 채팅이라, 실패해도 예외를 밖으로 내지 않는다. */
    public void add(ChatMessage message) {
        if (!enabled) {
            return;
        }
        try {
            redis.opsForStream().add(
                    StreamRecords.newRecord().in(KEY).ofMap(Map.of(
                            CHAT_ID, message.chatId(), CONTENT, message.content(),
                            "userId", message.userId().toString(), "nickname", message.nickname(),
                            "createdAt", message.createdAt().toString())),
                    XAddOptions.maxlen(MAX_LENGTH).approximateTrimming(true));
        } catch (DataAccessException e) {
            log.warn("판별 대기열에 넣지 못해 이 채팅은 판별하지 않는다: {}", e.getClass().getSimpleName());
        }
    }

    /** 소비자 그룹을 만든다. Stream이 아직 없어도 만들도록 MKSTREAM을 켠다. 이미 있으면 그대로 쓴다. */
    public void createGroup() {
        try {
            redis.execute((RedisCallback<String>) connection -> connection.streamCommands()
                    .xGroupCreate(KEY.getBytes(StandardCharsets.UTF_8), GROUP, ReadOffset.from("0-0"), true));
        } catch (DataAccessException e) {
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            if (!cause.contains("BUSYGROUP")) {
                throw e;
            }
        }
    }

    /**
     * 아직 아무도 안 가져간 채팅을 최대 count개 가져온다. 없으면 빈 목록이다.
     * BLOCK은 쓰지 않는다. Lettuce는 BLOCK 읽기마다 전용 연결을 따로 잡기 때문이다.
     */
    public List<Entry> readNew(String consumer, int count) {
        return withGroup(() -> toEntries(redis.opsForStream().read(
                Consumer.from(GROUP, consumer),
                StreamReadOptions.empty().count(count),
                StreamOffset.create(KEY, ReadOffset.lastConsumed()))));
    }

    /** minIdle 넘게 ACK되지 않은 채팅을 최대 count개 본다. 가져오지는 않는다. */
    public List<Pending> findIdle(Duration minIdle, int count) {
        return withGroup(() -> redis.opsForStream().pending(KEY, GROUP, Range.unbounded(), count, minIdle).stream()
                .map(message -> new Pending(message.getIdAsString(), message.getTotalDeliveryCount()))
                .toList());
    }

    // Redis 데이터가 유실되면 새 XADD가 Stream만 복구한다. 읽기 전에 소비자 그룹도 다시 만든다.
    private <T> T withGroup(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (DataAccessException e) {
            if (!String.valueOf(e.getMostSpecificCause().getMessage()).contains("NOGROUP")) {
                throw e;
            }
            createGroup();
            return operation.get();
        }
    }

    /** 남은 채팅을 내 몫으로 가져온다. 그사이 다른 워커가 가져간 채팅은 minIdle을 다시 보고 건너뛴다. */
    public List<Entry> claim(String consumer, Duration minIdle, List<String> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return toEntries(redis.opsForStream().claim(KEY, GROUP, consumer, minIdle,
                ids.stream().map(RecordId::of).toArray(RecordId[]::new)));
    }

    public void ack(List<String> ids) {
        if (!ids.isEmpty()) {
            redis.opsForStream().acknowledge(KEY, GROUP, ids.toArray(String[]::new));
        }
    }

    private static List<Entry> toEntries(List<MapRecord<String, Object, Object>> records) {
        if (records == null) {
            return List.of();
        }
        return records.stream().map(record -> {
            var fields = record.getValue();
            // 이전 버전의 대기 항목에는 작성자 정보가 없다.
            var message = new ChatMessage((String) fields.get(CHAT_ID),
                    fields.get("userId") == null ? null : Long.valueOf((String) fields.get("userId")),
                    (String) fields.get("nickname"), UserRole.USER, (String) fields.get(CONTENT),
                    fields.get("createdAt") == null ? null : LocalDateTime.parse((String) fields.get("createdAt")));
            return new Entry(record.getId().getValue(), message);
        }).toList();
    }

    /** id는 Stream 안의 번호(예: 1765500000000-0)다. 채팅 번호(chatId)와 다르다. */
    public record Entry(String id, ChatMessage message) {
        public String content() {
            return message.content();
        }
    }

    public record Pending(String id, long deliveries) {
    }
}
