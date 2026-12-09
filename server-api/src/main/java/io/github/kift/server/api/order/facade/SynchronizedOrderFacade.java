package io.github.kift.server.api.order.facade;

import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 1단계: synchronized로 주문 생성 트랜잭션 전체를 감싼다.
 *
 * <p>락 획득 → 트랜잭션(재고 차감 + 주문 저장) 커밋 → 락 해제 순서가 되므로,
 * 다음 요청은 항상 커밋된 재고를 읽는다.
 * 이 클래스에는 @Transactional을 붙이지 않는다. 붙이면 커밋이 다시 락 해제 뒤로 밀린다.
 *
 * <p>한계: 모든 이벤트의 주문이 하나의 락으로 직렬화되고, 서버가 2대 이상이면 소용없다.
 */
@Component
@RequiredArgsConstructor
public class SynchronizedOrderFacade implements OrderCreator {

    private final OrderService orderService;

    @Override
    public synchronized OrderCreateResponse create(Long userId, String eventId) {
        return orderService.create(userId, eventId);
    }
}
