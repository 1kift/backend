package io.github.kift.server.chat.message.service;

import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChatService {
    private final ChatHistoryRepository chatHistoryRepository;

    public void sendMessage(String nickname, ChatMessageRequest request) {
        ChatMessageResponse response = new ChatMessageResponse(
                UUID.randomUUID().toString(),
                nickname,
                request.getContent(),
                LocalDateTime.now(ZoneId.of("Asia/Seoul"))
        );

        // Redis List에 채팅 내역 저장
        chatHistoryRepository.saveAndPublish(response);

    }
}
