package io.github.kift.server.api.order.stock;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 0단계: 아무 동시성 처리도 하지 않은 재고 선점 (초과 판매 재현용).
 *
 * <p>읽기(조회) → 판단(hasStock) → 쓰기(dirty checking) 사이에 틈이 있어서,
 * 여러 트랜잭션이 같은 remainingStock 값을 읽고 모두 통과하면
 * 재고보다 많은 주문이 생기고(oversell) 차감도 서로 덮어쓴다(lost update).
 */
@Component
@ConditionalOnProperty(name = "kift.order.stock-strategy", havingValue = "no-lock", matchIfMissing = true)
@RequiredArgsConstructor
public class NoLockStockReserver implements StockReserver {

    private final EventRepository eventRepository;

    @Override
    public EventEntity reserve(String eventId, int quantity) {
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.EVENT_NOT_FOUND));

        if (!event.hasStock(quantity)) {
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }

        event.decreaseStock(quantity);

        return event;
    }
}
