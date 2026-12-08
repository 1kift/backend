package io.github.kift.server.chat.moderation;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.chat.entity.SanctionType;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/chats")
public class ChatAdminController {

    private final ChatAdminService service;

    @PostMapping("/messages/{chatId}/warnings")
    public ApiResponse<ChatAdminService.SanctionView> warn(@PathVariable UUID chatId, @Valid @RequestBody SanctionRequest request) {
        return ApiResponse.ok(service.sanction(chatId.toString(), SanctionType.WARNING, request.reason()));
    }

    @PostMapping("/messages/{chatId}/bans")
    public ApiResponse<ChatAdminService.SanctionView> ban(@PathVariable UUID chatId, @Valid @RequestBody SanctionRequest request) {
        return ApiResponse.ok(service.sanction(chatId.toString(), SanctionType.BAN, request.reason()));
    }

    @GetMapping("/sanctions")
    public ApiResponse<PageResponse<ChatAdminService.SanctionView>> list(
            @RequestParam(defaultValue = "true") boolean activeOnly,
            @RequestParam(required = false) @Positive Long userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(service.list(activeOnly, userId, page, size));
    }

    @GetMapping("/sanctions/{id}/evidence")
    public ApiResponse<ChatAdminService.EvidenceView> evidence(@PathVariable @Positive Long id) {
        return ApiResponse.ok(service.findEvidence(id));
    }

    @PostMapping("/sanctions/{id}/revoke")
    public ApiResponse<ChatAdminService.SanctionView> revoke(@PathVariable @Positive Long id) {
        return ApiResponse.ok(service.revoke(id));
    }

    @PostMapping("/messages/{chatId}/hide")
    public ApiResponse<ChatVisibilityEvent> hide(@PathVariable UUID chatId) {
        return ApiResponse.ok(service.hide(chatId.toString()));
    }

    public record SanctionRequest(@NotNull SanctionReason reason) {}
}
