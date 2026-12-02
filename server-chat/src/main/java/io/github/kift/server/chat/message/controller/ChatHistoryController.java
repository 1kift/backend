package io.github.kift.server.chat.message.controller;

import io.github.kift.server.chat.message.service.ChatHistoryService;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/events")
public class ChatHistoryController {

    private final ChatHistoryService chatHistoryService;

    @GetMapping("/{eventId}/chats")
    public List<ChatMessageResponse> getRecentMessages(
            @PathVariable("eventId") Long eventId) {

        if (eventId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "잘못된 이벤트 ID입니다."
            );
        }

        return chatHistoryService.getRecentMessages(eventId);
    }
}
