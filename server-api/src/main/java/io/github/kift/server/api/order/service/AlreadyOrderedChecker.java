package io.github.kift.server.api.order.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 재고를 건드리기 전에, 이미 유효한 주문이 있는 계정의 요청을 락 없는 조회 한 번으로 돌려보낸다.
 *
 * <p>없으면 중복 요청도 재고를 먼저 줄였다가 유니크 제약에서 롤백된다. 그동안 인기 이벤트 row 락을 잡고,
 * 4단계 Redis 방식에서는 보상 전까지 Redis 재고를 차지해 다른 사람이 품절 응답을 받을 수 있다.
 *
 * <p>원자적인 확인이 아니다. 첫 주문이 커밋되기 전에 동시에 들어온 요청은 여기를 통과하고,
 * 그런 요청은 OrderService.create()의 유니크 제약(uk_orders_user_active_event)이 막는다.
 * 이 클래스는 "이미 주문한 뒤 다시 누르는" 요청을 싸게 거르는 1차 방어선이다.
 *
 * <p>트랜잭션 밖에서 부른다. OrderService.create() 안에서 부르면 REPEATABLE READ 스냅샷이 재고 조회보다 먼저 잡힌다.
 */
@Component
@RequiredArgsConstructor
public class AlreadyOrderedChecker {

    private final OrderRepository orderRepository;

    public void check(Long userId, String eventId) {
        if (orderRepository.existsActiveOrder(userId, eventId)) {
            throw new BusinessException(OrderErrorCode.ALREADY_ORDERED);
        }
    }
}
