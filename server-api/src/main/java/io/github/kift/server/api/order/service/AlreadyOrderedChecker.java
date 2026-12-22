package io.github.kift.server.api.order.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.dto.ExistingOrderResponse;
import io.github.kift.server.api.order.exception.AlreadyOrderedException;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 이미 유효한 주문이 있는 계정의 요청을 걸러내고, 409 응답에 그 주문 정보를 붙인다.
 *
 * <p>check: 재고를 건드리기 전에 락 없는 조회 한 번으로 돌려보낸다.
 * 없으면 중복 요청도 재고를 먼저 줄였다가 유니크 제약에서 롤백된다. 그동안 인기 이벤트 row 락을 잡고,
 * 4단계 Redis 방식에서는 보상 전까지 Redis 재고를 차지해 다른 사람이 품절 응답을 받을 수 있다.
 *
 * <p>check는 원자적인 확인이 아니다. 첫 주문이 커밋되기 전에 동시에 들어온 요청은 여기를 통과하고,
 * 그런 요청은 OrderService.create()의 유니크 제약(uk_orders_user_active_event)이 막는다.
 * 이 경우 OrderService는 주문 정보 없이 ALREADY_ORDERED를 던지므로, withExistingOrder로 정보를 붙인다.
 *
 * <p>트랜잭션 밖에서 부른다. 사전 조회는 비싼 작업(락, Redis, DB 재고)보다 앞에 있어야 하고,
 * 주문 정보 조회는 롤백이 끝난 뒤 다른 요청이 커밋한 주문을 읽어야 한다.
 */
@Component
@RequiredArgsConstructor
public class AlreadyOrderedChecker {

    private final OrderRepository orderRepository;

    /** 유효한 주문이 있으면 그 정보를 담아 AlreadyOrderedException을 던진다. */
    public void check(Long userId, String eventId) {
        orderRepository.findActiveOrder(userId, eventId).ifPresent(order -> {
            throw new AlreadyOrderedException(ExistingOrderResponse.of(order, LocalDateTime.now()));
        });
    }

    /**
     * 주문 정보 없이 던져진 ALREADY_ORDERED(유니크 제약 위반)에 기존 주문 정보를 붙여 돌려준다.
     * 다른 예외이거나, 다시 조회했을 때 그 사이 주문이 만료돼 없으면 받은 예외를 그대로 돌려준다.
     */
    public RuntimeException withExistingOrder(RuntimeException e, Long userId, String eventId) {
        if (e instanceof AlreadyOrderedException
                || !(e instanceof BusinessException be)
                || be.getErrorCode() != OrderErrorCode.ALREADY_ORDERED) {
            return e;
        }
        return orderRepository.findActiveOrder(userId, eventId)
                .<RuntimeException>map(order -> new AlreadyOrderedException(ExistingOrderResponse.of(order, LocalDateTime.now())))
                .orElse(e);
    }
}
