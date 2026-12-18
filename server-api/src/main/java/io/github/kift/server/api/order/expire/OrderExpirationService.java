package io.github.kift.server.api.order.expire;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 결제하지 않은 채 만료 시각이 지난 주문을 EXPIRED로 바꾸고 DB 재고를 되돌린다. 주문 하나 = 트랜잭션 하나.
 *
 * <p>주문 row를 잠그고 PENDING일 때만 바꾼다. 결제 확인(PaymentService.sync)도 같은 row를 잠그므로
 * 먼저 잡은 쪽이 이기고, 뒤에 온 쪽은 바뀐 상태를 보고 물러난다. 서버 여러 대에서 동시에 돌아도 한 번만 복구된다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderExpirationService {

    private final OrderRepository orderRepository;
    private final EventRepository eventRepository;

    /**
     * @return 재고를 되돌렸으면 그 내용, 처리할 것이 없었으면 empty
     */
    @Transactional
    public Optional<RestoredStock> expire(Long orderId, LocalDateTime threshold) {
        OrderEntity order = orderRepository.findForUpdateById(orderId).orElse(null);

        // 조회 뒤 락을 잡기 전에 결제됐거나, 다른 서버가 먼저 만료시켰거나, 아직 시간 전인 주문
        if (order == null
                || order.getStatus() != OrderStatus.PENDING
                || !order.getExpiredAt().isBefore(threshold)) {
            return Optional.empty();
        }

        // 주문 생성은 이벤트 row → 유니크 인덱스(uk_orders_user_active_event) 순으로 잠근다.
        // 여기서도 이벤트를 먼저 잠가야 만료와 재주문이 겹칠 때 데드락이 나지 않는다. order.expire()보다 앞에 둔다.
        Optional<EventEntity> event = eventRepository.findForUpdateById(order.getEventId());

        order.expire();

        if (event.isEmpty()) {
            // 예외를 던지면 같은 주문이 매 주기 실패를 반복한다. 되돌릴 재고가 없으니 주문만 만료시킨다.
            log.warn("이벤트가 없어 재고 복구 없이 주문만 만료 orderId={} eventId={}", orderId, order.getEventId());
            return Optional.empty();
        }

        // flushAutomatically로 위의 EXPIRED 변경을 먼저 내보낸 뒤 UPDATE한다.
        eventRepository.restoreStock(order.getEventId(), order.getQuantity());
        return Optional.of(new RestoredStock(event.get().getEventId(), order.getUserId(), order.getQuantity()));
    }
}
