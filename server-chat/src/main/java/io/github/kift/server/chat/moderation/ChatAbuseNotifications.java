package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatAbuseNotifications implements MessageListener {
    public static final ChannelTopic TOPIC = new ChannelTopic("chat:abuse-notices");

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final SimpMessagingTemplate messaging;

    // 판별 워커와 작성자의 WebSocket이 서로 다른 서버에 있을 수 있다.
    @TransactionalEventListener
    public void publish(Notice notice) {
        try {
            redis.convertAndSend(TOPIC.getTopic(), json.writeValueAsString(notice));
        } catch (RuntimeException e) {
            // 이미 커밋한 제재는 알림 실패로 재처리하지 않는다.
            log.warn("욕설 제재 알림 발행 실패: {}", e.getClass().getSimpleName());
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        var notice = json.readValue(message.getBody(), Notice.class);
        boolean banned = notice.sanctionType() == SanctionType.BAN;
        String text = banned ? "욕설 경고 3회로 채팅이 정지되었습니다."
                : "욕설 경고 " + notice.warningCount() + "/3회입니다. 3회 누적 시 채팅이 정지됩니다.";
        messaging.convertAndSendToUser(notice.email(), "/queue/errors",
                new Response(banned ? "CHAT_SANCTIONED" : "CHAT_WARNING", text,
                        notice.sanctionType(), notice.warningCount()));
    }

    public record Notice(String email, long warningCount, SanctionType sanctionType) {}

    public record Response(String code, String message, SanctionType sanctionType, long warningCount) {}
}
