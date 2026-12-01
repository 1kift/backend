package io.github.kift.server.chat.message.controller;

import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import jakarta.validation.Valid;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.stereotype.Controller;

import java.time.LocalDateTime;
import java.util.UUID;

@Controller
public class ChatController {

    //클라이언트 메시지 수신 목적지 : /app/chat/send
    @MessageMapping("/chat/send")

    //처리된 메시지를 해당 목적지의 구독자에게 전달
    @SendTo("/topic/chat")
    public ChatMessageResponse sendMessage(@Valid @Payload ChatMessageRequest request){

        //V1: DB 저장 및 인증 없이 실시간 채팅 송수신 처리
        return new ChatMessageResponse(
                UUID.randomUUID().toString(),   // 메시지 고유 식별자
                request.getNickname(),          // 작성자 표시 이름
                request.getContent(),           // 채팅 내용
                LocalDateTime.now()                   // 서버 기준 메시지 생성 시점
        );
    }
}
