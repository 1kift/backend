package io.github.kift.server.chat.message.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.chat.message.service.ChatHistoryService;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/chats")
public class ChatHistoryController { //화면이 시작될때 바로 실행되어서 이전 대화를 가지고 옴

    private final ChatHistoryService chatHistoryService;

    @GetMapping
    public ApiResponse<List<ChatMessageResponse>> getRecentMessages() {

        return ApiResponse.ok(
                chatHistoryService.getRecentMessages()
        );
    }
}
