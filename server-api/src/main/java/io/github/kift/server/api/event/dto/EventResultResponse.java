package io.github.kift.server.api.event.dto;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.product.entity.ProductEntity;

import java.util.List;

/**
 * 로그인한 회원에게 보여 주는 이벤트 결과 (상품명, 가격, 수량, 당첨자).
 * 상품 코드 같은 관리용 정보는 노출하지 않는다. 관리자용 상세는 EventResponse 를 쓴다.
 *
 * @param winners 선착순(주문 생성 순)으로 정렬한 당첨자. 결제 완료가 없으면 빈 목록
 */
public record EventResultResponse(
        String eventId,
        String productName,
        int price,
        int totalStock,
        int remainingStock,
        List<EventWinnerResponse> winners
) {

    public static EventResultResponse of(EventEntity event, ProductEntity product, List<EventWinnerResponse> winners) {
        return new EventResultResponse(
                event.getEventId(),
                product.getName(),
                event.getPrice(),
                event.getTotalStock(),
                event.getRemainingStock(),
                List.copyOf(winners)
        );
    }
}
