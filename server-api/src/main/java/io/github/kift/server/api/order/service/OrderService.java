package io.github.kift.server.api.order.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.stock.StockReserver;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class OrderService implements OrderCreator {

    // 4단계 Redis 재고 Facade도 같은 수량만큼 Redis 재고를 줄여야 해서 public으로 연다.
    public static final int ORDER_QUANTITY = 1;
    static final long ORDER_EXPIRE_MINUTES = 1;

    private final OrderRepository orderRepository;
    private final StockReserver stockReserver;

    /**
     * 구매하기 버튼: 재고를 선점하고 결제 대기(PENDING) 주문을 만든다.
     * 재고 차감과 주문 저장은 한 트랜잭션이다. 어느 쪽이든 실패하면 둘 다 롤백된다.
     */
    @Override
    @Transactional
    public OrderCreateResponse create(Long userId, String eventId) {
        LocalDateTime now = LocalDateTime.now();

        EventEntity event = stockReserver.reserve(eventId, ORDER_QUANTITY);

        // 예외가 나면 위의 재고 차감도 롤백된다.
        if (!event.isOpen(now)) {
            throw new BusinessException(OrderErrorCode.EVENT_NOT_OPEN);
        }

        OrderEntity order = OrderEntity.pending(
                userId,
                event.getId(),
                ORDER_QUANTITY,
                event.getPrice() * ORDER_QUANTITY,
                now.plusMinutes(ORDER_EXPIRE_MINUTES)
        );
        try {
            // 같은 계정의 유효한 주문이 이미 있으면 유니크 제약에서 걸린다. flush 해서 여기서 잡는다.
            orderRepository.saveAndFlush(order);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(OrderErrorCode.ALREADY_ORDERED);
        }

        return OrderCreateResponse.from(order);
    }
}
