package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.moderation.redis.ModerationStream;
import io.github.kift.server.chat.moderation.redis.ModerationStream.Entry;
import io.github.kift.server.chat.moderation.redis.ModerationStream.Pending;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 진짜 AI와 Redis 대신 가짜를 쓴다. Stream 명령 자체는 eval의 ChatModerationFlowTest가 실제 Redis로 본다.
@ExtendWith(MockitoExtension.class)
class ChatModerationWorkerTest {

    @Mock ModerationStream stream;
    @Mock MessageClassifier classifier;
    @Mock ChatHistoryRepository history;
    ChatModerationWorker worker;

    private final List<ChatMessage> warnings = new ArrayList<>();
    private final Entry normal = entry(1, "오픈 몇 시예요?");
    private final Entry abuse = entry(2, "욕설");
    private final Entry missing = entry(3, "답에서 빠질 채팅");

    private Entry entry(int id, String content) {
        return new Entry(id + "-0", new ChatMessage("chat-" + id, 17L, "회원", UserRole.USER, content, LocalDateTime.now()));
    }

    @BeforeEach
    void setUp() {
        worker = new ChatModerationWorker(stream, classifier, history, warnings::add, 50, 1);
    }

    @Test
    void 문제_채팅만_가리고_답이_있는_채팅만_ACK한다() {
        when(classifier.classifyAll(List.of(normal.content(), abuse.content(), missing.content())))
                .thenReturn(Map.of(0, Optional.empty(), 1, Optional.of(SanctionReason.ABUSE)));

        worker.judge(List.of(normal, abuse, missing));

        verify(history).maskAndPublish(ChatVisibilityEvent.masked("chat-2"));
        assertThat(warnings).containsExactly(abuse.message());
        verify(history, never()).maskAndPublish(ChatVisibilityEvent.masked("chat-1"));
        verify(stream).ack(List.of("1-0", "2-0"));   // 답에서 빠진 3-0은 남겨 두어 다시 판별한다
        assertThat(worker.stats()).isEqualTo(new ChatModerationWorker.Stats(2, 1, 0, 0));
    }

    @Test
    void 판별이_실패하면_아무것도_ACK하지_않고_예외를_밖으로_내지_않는다() {
        when(classifier.classifyAll(any())).thenThrow(new IllegalStateException("GMS 시간 초과"));

        worker.judge(List.of(normal, abuse));

        verifyNoInteractions(history);
        verify(stream, never()).ack(any());
        assertThat(worker.stats().failedBatches()).isEqualTo(1);
    }

    @Test
    void 오래_남은_채팅은_가져와_다시_판별하고_세_번_실패한_채팅은_포기한다() {
        when(stream.findIdle(ChatModerationWorker.RETRY_AFTER, 50))
                .thenReturn(List.of(new Pending("2-0", ChatModerationWorker.MAX_DELIVERIES), new Pending("1-0", 1)));
        when(stream.claim("me", ChatModerationWorker.RETRY_AFTER, List.of("1-0"))).thenReturn(List.of(normal));
        when(classifier.classifyAll(List.of(normal.content()))).thenReturn(Map.of(0, Optional.empty()));

        worker.retryIdle("me");

        verify(stream).ack(List.of("2-0"));   // 포기: 판별하지 않고 ACK
        verify(stream).ack(List.of("1-0"));   // 다시 판별해서 ACK
        verify(stream).claim(eq("me"), eq(ChatModerationWorker.RETRY_AFTER), eq(List.of("1-0")));
        assertThat(worker.stats()).isEqualTo(new ChatModerationWorker.Stats(1, 0, 0, 1));
    }
}
