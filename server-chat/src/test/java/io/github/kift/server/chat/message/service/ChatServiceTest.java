package io.github.kift.server.chat.message.service;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.exception.ChatRateLimitedException;
import io.github.kift.server.chat.exception.ChatStorageException;
import io.github.kift.server.chat.exception.ChatUnauthorizedException;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.dto.MessageType;
import io.github.kift.server.chat.message.redis.ChatRateLimiter;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock ChatHistoryRepository history;
    @Mock UserRepository users;
    @Mock ChatRateLimiter rateLimiter;
    @InjectMocks ChatService service;

    @Test
    void 닉네임이_변경되면_다음_메시지부터_현재_닉네임을_사용한다() {
        UserEntity user = UserEntity.createAdmin("user@example.test", "fixture", "이름", "이전", "01000000412");
        when(users.findByIdAndDeletedFalse(17L)).thenReturn(Optional.of(user));
        when(rateLimiter.check(eq(17L), anyString())).thenReturn(ChatRateLimiter.Decision.ALLOWED);

        service.sendMessage(17L, request());
        user.updateProfile("이름", "변경", "01000000412");
        service.sendMessage(17L, request());

        ArgumentCaptor<ChatMessage> message = ArgumentCaptor.forClass(ChatMessage.class);
        verify(history, times(2)).saveAndPublish(message.capture());
        assertThat(message.getAllValues()).extracting(ChatMessage::nickname).containsExactly("이전", "변경");
        assertThat(message.getValue().userId()).isEqualTo(17L);
        assertThat(message.getValue().role()).isEqualTo(UserRole.ADMIN);
        assertThat(message.getValue().messageType()).isEqualTo(MessageType.CHAT);
    }

    @Test
    void 연결_후_탈퇴한_회원은_저장이나_발행_전에_차단한다() {
        assertThatThrownBy(() -> service.sendMessage(17L, request())).isInstanceOf(ChatUnauthorizedException.class);
        verifyNoInteractions(history, rateLimiter);
    }

    @Test
    void 도배로_차단되면_공개_이력과_원본을_저장하거나_발행하지_않는다() {
        when(users.findByIdAndDeletedFalse(17L)).thenReturn(Optional.of(member()));
        when(rateLimiter.check(eq(17L), anyString())).thenReturn(ChatRateLimiter.Decision.BLOCKED);

        assertThatThrownBy(() -> service.sendMessage(17L, request())).isInstanceOf(ChatRateLimitedException.class);
        verifyNoInteractions(history);
    }

    @Test
    void Redis_도배_검사_장애에는_검사를_우회하지_않는다() {
        when(users.findByIdAndDeletedFalse(17L)).thenReturn(Optional.of(member()));
        when(rateLimiter.check(eq(17L), anyString())).thenThrow(new ChatStorageException("Redis 연결 실패", null));

        assertThatThrownBy(() -> service.sendMessage(17L, request())).isInstanceOf(ChatStorageException.class);
        verifyNoInteractions(history);
    }

    private UserEntity member() {
        return UserEntity.create("user@example.test", "fixture", "이름", "닉네임", "01000000412");
    }

    private ChatMessageRequest request() {
        ChatMessageRequest request = new ChatMessageRequest();
        ReflectionTestUtils.setField(request, "content", "채팅 메시지");
        return request;
    }
}
