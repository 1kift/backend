package io.github.kift.server.api.event.dto;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.entity.EventStatus;
import io.github.kift.domain.product.entity.ProductEntity;

import java.time.LocalDateTime;

/**
 * 이벤트 응답. 내부 PK(id, productId)는 노출하지 않고 eventId 와 상품 코드(productCode)를 외부 식별자로 쓴다.
 */
public record EventResponse(
        String eventId,
        String productCode,
        String productName,
        int price,
        int totalStock,
        int remainingStock,
        LocalDateTime openAt,
        LocalDateTime closeAt,
        EventStatus status
) {

    public static EventResponse from(EventEntity event, ProductEntity product) {
        return new EventResponse(
                event.getEventId(),
                product.getCode(),
                product.getName(),
                event.getPrice(),
                event.getTotalStock(),
                event.getRemainingStock(),
                event.getOpenAt(),
                event.getCloseAt(),
                event.getStatus()
        );
    }
}
