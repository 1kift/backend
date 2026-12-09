package io.github.kift.server.api.order.stock;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 1단계 (실패 재현용): 트랜잭션 안에서 synchronized로 재고 선점 구간을 감싼다.
 *
 * <p>reserve()는 OrderService.create의 트랜잭션 안에서 실행된다.
 * 모니터 락은 reserve()가 반환될 때 풀리지만, 차감한 재고는 그 뒤 트랜잭션이 커밋될 때 반영된다.
 * 락이 풀린 뒤 커밋되기 전에 다음 요청이 아직 줄지 않은 재고를 읽으므로 초과 판매가 여전히 생긴다.
 */
@Component
@ConditionalOnProperty(name = "kift.order.stock-strategy", havingValue = "synchronized")
@RequiredArgsConstructor
public class SynchronizedStockReserver implements StockReserver {

    private final EventRepository eventRepository;

    @Override
    public synchronized EventEntity reserve(String eventId, int quantity) {
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.EVENT_NOT_FOUND));

        if (!event.hasStock(quantity)) {
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }

        event.decreaseStock(quantity);

        return event;
    }
}
