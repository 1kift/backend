package io.github.kift.server.api.order.stock;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 2단계 ①: 비관적 락. SELECT ... FOR UPDATE로 이벤트 row에 배타 락(X락)을 걸고 재고를 읽는다.
 *
 * <p>락은 호출자(OrderService.create) 트랜잭션이 커밋되거나 롤백될 때 풀린다.
 * 그래서 다음 요청은 항상 커밋된 최신 재고를 읽는다. 락이 DB에 있으므로 서버가 여러 대여도 동작한다.
 *
 * <p>한계: 같은 이벤트의 요청은 완전히 직렬화되고, 기다리는 동안 DB 커넥션을 잡고 있다.
 */
@Component
@ConditionalOnProperty(name = "kift.order.stock-strategy", havingValue = "pessimistic")
@RequiredArgsConstructor
public class PessimisticLockStockReserver implements StockReserver {

    private final EventRepository eventRepository;

    @Override
    public EventEntity reserve(String eventId, int quantity) {
        EventEntity event = eventRepository.findForUpdateByEventId(eventId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.EVENT_NOT_FOUND));

        if (!event.hasStock(quantity)) {
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }

        event.decreaseStock(quantity);

        return event;
    }
}
