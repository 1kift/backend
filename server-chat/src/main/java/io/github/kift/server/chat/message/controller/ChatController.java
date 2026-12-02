package io.github.kift.server.chat.message.controller;

import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.service.ChatService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    //클라이언트 메시지 수신 목적지 : /app/chat/send
    @MessageMapping("/chat/{eventId}/send")
    public void sendMessage(
            @DestinationVariable("eventId") Long eventId,
            @Valid @Payload ChatMessageRequest request) {

        if (eventId <=0) {
            throw new IllegalArgumentException("잘못된 이벤트 입니다.");
        }

        chatService.sendMessage(eventId, request);

    }
}
