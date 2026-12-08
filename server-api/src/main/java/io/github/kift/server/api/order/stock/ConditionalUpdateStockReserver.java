package io.github.kift.server.api.order.stock;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 2단계 ③: 조건부 UPDATE. 재고 확인과 차감을 UPDATE 한 문장으로 처리한다.
 *
 * <p>UPDATE event SET remaining_stock = remaining_stock - q WHERE event_id = ? AND remaining_stock >= q
 *
 * <p>UPDATE는 스냅샷이 아니라 최신 커밋 값을 읽고(current read), 그 row에 X락을 건 채 조건을 확인한다.
 * 애플리케이션이 "읽기 → 판단 → 쓰기"를 나눠 하지 않으므로 그 사이에 끼어들 틈이 없다.
 * 계산도 DB가 하므로(remaining_stock - q) 갱신 유실도 없다.
 *
 * <p>바뀐 row가 0이면 재고가 부족하거나 이벤트가 없다. 둘은 조회로 구분한다.
 */
@Component
@ConditionalOnProperty(name = "kift.order.stock-strategy", havingValue = "conditional-update")
@RequiredArgsConstructor
public class ConditionalUpdateStockReserver implements StockReserver {

    private final EventRepository eventRepository;

    @Override
    public EventEntity reserve(String eventId, int quantity) {
        int updated = eventRepository.decreaseStockIfAvailable(eventId, quantity);

        // 차감 뒤에 읽으므로 자기 트랜잭션이 줄인 재고가 보인다. 가격과 PK는 주문 생성에 필요하다.
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.EVENT_NOT_FOUND));

        if (updated == 0) {
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }

        return event;
    }
}
