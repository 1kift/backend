package io.github.kift.server.chat.message.service;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.chat.entity.SanctionType;
import io.github.kift.server.chat.exception.ChatRateLimitedException;
import io.github.kift.server.chat.exception.ChatStorageException;
import io.github.kift.server.chat.exception.ChatUnauthorizedException;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.redis.ChatRateLimiter;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.moderation.ChatSanctionService;
import io.github.kift.server.chat.moderation.redis.ModerationStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock ChatHistoryRepository history;
    @Mock ChatSanctionService sanctions;
    @Mock ChatRateLimiter rateLimiter;
    @Mock ModerationStream moderationStream;
    ChatService service;

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T00:00:00Z"), ZoneId.of("Asia/Seoul"));

    @BeforeEach
    void setUp() {
        service = new ChatService(history, sanctions, rateLimiter, moderationStream, clock);
    }

    @Test
    void 닉네임이_변경되면_다음_메시지부터_현재_닉네임을_사용한다() {
        UserEntity user = UserEntity.createAdmin("user@example.test", "fixture", "이름", "이전", "01000000412");
        when(sanctions.requireEligibleSender(17L)).thenReturn(user);

        service.sendMessage(17L, request());
        user.updateProfile("이름", "변경", "01000000412");
        service.sendMessage(17L, request());

        ArgumentCaptor<ChatMessage> message = ArgumentCaptor.forClass(ChatMessage.class);
        verify(history, times(2)).saveAndPublish(message.capture());
        assertThat(message.getAllValues()).extracting(ChatMessage::nickname).containsExactly("이전", "변경");
        assertThat(message.getValue().userId()).isEqualTo(17L);
        assertThat(message.getValue().role()).isEqualTo(UserRole.ADMIN);
        verify(sanctions, times(2)).requireEligibleSender(17L);
        verifyNoMoreInteractions(sanctions);
        verifyNoInteractions(rateLimiter);
    }

    @ParameterizedTest
    @ValueSource(strings = {"채팅 메시지", "씨발!", "ㅅㅂ", "개새끼", "쓰바로마 제제이야", "시발점이 어디예요?"})
    void 일반_회원의_메시지는_내용에_관계없이_원문을_판별_대기열에_넣는다(String content) {
        when(sanctions.requireEligibleSender(17L)).thenReturn(member());
        when(rateLimiter.check(eq(17L), anyString())).thenReturn(ChatRateLimiter.Decision.ALLOWED);

        service.sendMessage(17L, request(content));

        ArgumentCaptor<ChatMessage> published = ArgumentCaptor.forClass(ChatMessage.class);
        var order = inOrder(history, moderationStream);
        order.verify(history).saveAndPublish(published.capture());
        assertThat(published.getValue().content()).isEqualTo(content);
        order.verify(moderationStream).add(published.getValue());
        verify(sanctions).requireEligibleSender(17L);
        verifyNoMoreInteractions(sanctions, history, moderationStream);
    }

    @Test
    void 관리자의_메시지는_판별하지_않는다() {
        when(sanctions.requireEligibleSender(17L)).thenReturn(
                UserEntity.createAdmin("user@example.test", "fixture", "이름", "관리자", "01000000412"));

        service.sendMessage(17L, request());

        verify(history).saveAndPublish(any());
        verifyNoInteractions(moderationStream);
    }

    @Test
    void 연결_후_탈퇴한_회원은_저장이나_발행_전에_차단한다() {
        when(sanctions.requireEligibleSender(17L)).thenThrow(new ChatUnauthorizedException());
        assertThatThrownBy(() -> service.sendMessage(17L, request())).isInstanceOf(ChatUnauthorizedException.class);
        verifyNoInteractions(history, rateLimiter);
    }

    @Test
    void 도배로_차단되면_공개_이력과_원본을_저장하거나_발행하지_않는다() {
        when(sanctions.requireEligibleSender(17L)).thenReturn(member());
        when(rateLimiter.check(eq(17L), anyString())).thenReturn(ChatRateLimiter.Decision.BLOCKED);
        when(sanctions.handleSpam(any()))
                .thenThrow(ChatRateLimitedException.issued(ChatSanctionEntity.create(
                        1L, SanctionType.WARNING, SanctionReason.SPAM, LocalDateTime.now(clock).plusSeconds(30))));

        assertThatThrownBy(() -> service.sendMessage(17L, request())).isInstanceOf(ChatRateLimitedException.class);
        ArgumentCaptor<ChatMessage> candidate = ArgumentCaptor.forClass(ChatMessage.class);
        verify(sanctions).handleSpam(candidate.capture());
        assertThat(candidate.getValue().content()).isEqualTo("채팅 메시지");
        verifyNoInteractions(history, moderationStream);
    }

    @Test
    void Redis_도배_검사_장애에는_검사를_우회하지_않는다() {
        when(sanctions.requireEligibleSender(17L)).thenReturn(member());
        when(rateLimiter.check(eq(17L), anyString())).thenThrow(new ChatStorageException("Redis 연결 실패", null));

        assertThatThrownBy(() -> service.sendMessage(17L, request())).isInstanceOf(ChatStorageException.class);
        verifyNoInteractions(history);
    }

    @Test
    void 이미_제재된_회원은_Redis_검사나_경고_기록을_반복하지_않는다() {
        when(sanctions.requireEligibleSender(17L)).thenThrow(ChatRateLimitedException.active(
                ChatSanctionEntity.create(1L, SanctionType.BAN, SanctionReason.SPAM, null)));
        assertThatThrownBy(() -> service.sendMessage(17L, request())).isInstanceOf(ChatRateLimitedException.class);
        verifyNoInteractions(history, rateLimiter);
    }

    private UserEntity member() {
        return UserEntity.create("user@example.test", "fixture", "이름", "닉네임", "01000000412");
    }

    private ChatMessageRequest request() {
        return request("채팅 메시지");
    }

    private ChatMessageRequest request(String content) {
        ChatMessageRequest request = new ChatMessageRequest();
        ReflectionTestUtils.setField(request, "content", content);
        return request;
    }
}
