package io.github.kift.server.api.event.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.server.api.event.dto.EventCreateRequest;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.event.dto.EventResponse;
import io.github.kift.server.api.event.dto.EventResultResponse;
import io.github.kift.server.api.event.dto.EventSearchRequest;
import io.github.kift.server.api.event.dto.EventSummaryResponse;
import io.github.kift.server.api.event.dto.EventUpdateRequest;
import io.github.kift.server.api.event.service.EventService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * 목록 조회와 다음 이벤트 조회(/upcoming)는 메인 페이지에서 쓰므로 비로그인도 호출할 수 있다.
 * 이 두 API 는 상품 정보와 수량을 뺀 EventSummaryResponse 로 응답한다.
 * 이벤트 결과(/{eventId}/result)는 로그인한 회원 누구나 호출할 수 있다.
 * 단건 조회와 생성/수정/삭제는 ADMIN 만 호출할 수 있다 (SecurityConfig 참고).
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

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<PageResponse<EventSummaryResponse>> search(@ModelAttribute @Valid EventSearchRequest request) {
        return ApiResponse.ok(eventService.search(request), "이벤트 목록이 조회되었습니다.");
    }

    // 진행 중이거나 다음에 시작할 이벤트가 없으면 data 없이 응답한다.
    @GetMapping("/upcoming")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<EventSummaryResponse> getUpcoming() {
        return ApiResponse.ok(eventService.getUpcoming(), "이벤트가 조회되었습니다.");
    }

    @GetMapping("/{eventId}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<EventResponse> get(@PathVariable String eventId) {
        return ApiResponse.ok(eventService.get(eventId), "이벤트가 조회되었습니다.");
    }

    // 로그인한 회원 누구나: 상품명, 가격, 수량, 당첨자(결제 완료)
    @GetMapping("/{eventId}/result")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<EventResultResponse> getResult(@PathVariable String eventId,
                                                      @AuthenticationPrincipal CustomUserDetails principal) {
        Long userId = principal.getUser().getId();
        return ApiResponse.ok(eventService.getResult(eventId, userId), "이벤트 결과 조회 성공");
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
