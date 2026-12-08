package io.github.kift.server.api.order.stock;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 2단계 ②: 낙관적 락. 락 없이 읽고, 쓸 때 "읽은 뒤로 아무도 안 바꿨는지"를 버전으로 확인한다.
 *
 * <ol>
 *   <li>이벤트를 읽는다 (재고 s, 버전 v).</li>
 *   <li>UPDATE ... SET remaining_stock = s - q, stock_version = v + 1 WHERE id = ? AND stock_version = v</li>
 *   <li>바뀐 row가 0이면 그 사이에 누가 먼저 썼다는 뜻이다. StockVersionConflictException을 던져 트랜잭션을 롤백한다.</li>
 * </ol>
 *
 * <p>재시도는 여기서 하지 않는다. 같은 트랜잭션에서 다시 읽으면 REPEATABLE READ 스냅샷 때문에 옛 값이 보인다.
 * 트랜잭션 밖의 OptimisticRetryOrderFacade가 새 트랜잭션으로 다시 시도한다.
 *
 * <p>JPA @Version 대신 stockVersion 컬럼을 직접 다루는 이유는 EventEntity.stockVersion 주석 참고.
 */
@Component
@ConditionalOnProperty(name = "kift.order.stock-strategy", havingValue = "optimistic")
@RequiredArgsConstructor
public class OptimisticLockStockReserver implements StockReserver {

    private final EventRepository eventRepository;

    @Override
    public EventEntity reserve(String eventId, int quantity) {
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.EVENT_NOT_FOUND));

        if (!event.hasStock(quantity)) {
            throw new BusinessException(OrderErrorCode.OUT_OF_STOCK);
        }

        int updated = eventRepository.updateStockIfVersionMatches(
                event.getId(), event.getStockVersion(), event.getRemainingStock() - quantity);
        if (updated == 0) {
            throw new StockVersionConflictException(eventId);
        }

        // 벌크 UPDATE가 영속성 컨텍스트를 비웠으므로 다시 읽는다. 자기 트랜잭션이 바꾼 값은 보인다.
        return eventRepository.findByEventId(eventId).orElseThrow();
    }
}
