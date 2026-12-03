package io.github.kift.server.api.event.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.event.dto.EventCreateRequest;
import io.github.kift.server.api.event.dto.EventResponse;
import io.github.kift.server.api.event.dto.EventUpdateRequest;
import io.github.kift.server.api.event.service.EventService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * 이벤트 생성/수정/삭제는 ADMIN 만, 조회(GET)는 비로그인도 호출할 수 있다 (SecurityConfig 참고).
 * 외부 식별자는 내부 PK(id)가 아니라 eventId(UUID)다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventService eventService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<EventResponse> create(@RequestBody @Valid EventCreateRequest request) {
        return ApiResponse.ok(eventService.create(request), "이벤트가 등록되었습니다.");
    }

    @PutMapping("/{eventId}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<EventResponse> update(@PathVariable String eventId,
                                             @RequestBody @Valid EventUpdateRequest request) {
        return ApiResponse.ok(eventService.update(eventId, request), "이벤트가 수정되었습니다.");
    }

    @DeleteMapping("/{eventId}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<Void> delete(@PathVariable String eventId) {
        eventService.delete(eventId);
        return ApiResponse.ok(null, "이벤트가 삭제되었습니다.");
    }
}
