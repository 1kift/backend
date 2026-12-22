package io.github.kift.server.api.event.dto;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.entity.EventStatus;

import java.time.LocalDateTime;

/**
 * 비로그인 사용자에게도 보이는 이벤트 응답 (목록, 다음 이벤트).
 * 상품 정보(코드, 이름)와 수량 정보(totalStock, remainingStock)는 노출하지 않는다.
 * 관리자용 상세 정보는 EventResponse 를 쓴다.
 */
public record EventSummaryResponse(
        String eventId,
        int price,
        LocalDateTime openAt,
        LocalDateTime closeAt,
        EventStatus status
) {

    public static EventSummaryResponse from(EventEntity event) {
        return new EventSummaryResponse(
                event.getEventId(),
                event.getPrice(),
                event.getOpenAt(),
                event.getCloseAt(),
                event.getStatus()
        );
    }
}
