package io.github.kift.server.chat.message.controller;

import io.github.kift.server.chat.exception.ChatUnauthorizedException;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.service.ChatService;
import io.github.kift.server.chat.security.ChatUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

import java.security.Principal;

@Controller
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    // 클라이언트 메시지 수신 목적지: /app/chat/send
    // 로그인한 사용자(토큰으로 CONNECT 한 세션)만 보낼 수 있다. 작성자 닉네임은 토큰에서 꺼낸다.
    @MessageMapping("/chat/send")
    public void sendMessage(
            @Valid @Payload ChatMessageRequest request,
            Principal principal) {

        if (!(principal instanceof ChatUser user)) {
            throw new ChatUnauthorizedException();
        }

        chatService.sendMessage(user.nickname(), request);
    }
}
