package io.github.kift.server.chat.message.controller;

import io.github.kift.server.chat.exception.ChatTokenExpiredException;
import io.github.kift.server.chat.exception.ChatUnauthorizedException;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.service.ChatService;
import io.github.kift.server.chat.security.ChatUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.Principal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    @Mock ChatService chatService;
    @InjectMocks ChatController chatController;

    @Test
    void 로그인하지_않은_세션이면_ChatUnauthorizedException_이고_저장하지_않는다() {
        assertThatThrownBy(() -> chatController.sendMessage(request("안녕하세요"), null))
                .isInstanceOf(ChatUnauthorizedException.class);
        verify(chatService, never()).sendMessage(anyString(), any());
    }

    @Test
    void ChatUser_가_아닌_Principal_이면_ChatUnauthorizedException() {
        Principal anonymous = () -> "anonymous";

        assertThatThrownBy(() -> chatController.sendMessage(request("안녕하세요"), anonymous))
                .isInstanceOf(ChatUnauthorizedException.class);
    }

    @Test
    void 로그인한_사용자면_토큰의_닉네임으로_보낸다() {
        ChatMessageRequest request = request("안녕하세요");

        chatController.sendMessage(request, user(Instant.now().plusSeconds(60)));

        verify(chatService).sendMessage("길동", request);
    }

    @Test
    void 접속_중에_토큰이_만료됐으면_ChatTokenExpiredException_이고_저장하지_않는다() {
        assertThatThrownBy(() -> chatController.sendMessage(request("안녕하세요"), user(Instant.now().minusSeconds(1))))
                .isInstanceOf(ChatTokenExpiredException.class);
        verify(chatService, never()).sendMessage(anyString(), any());
    }

    private static ChatUser user(Instant expiresAt) {
        return new ChatUser("user@kift.io", "길동", expiresAt);
    }

    private static ChatMessageRequest request(String content) {
        ChatMessageRequest request = new ChatMessageRequest();
        ReflectionTestUtils.setField(request, "content", content);
        return request;
    }
}
