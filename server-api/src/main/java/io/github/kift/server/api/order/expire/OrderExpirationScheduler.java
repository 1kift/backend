package io.github.kift.server.api.order.expire;

import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 만료 시각이 지난 PENDING 주문을 주기적으로 EXPIRED로 바꾸고 재고를 되돌린다.
 *
 * <p>kift.order.expiration.enabled=false면 빈이 등록되지 않는다 (테스트에서 끈다).
 * 서버 여러 대에서 각각 돌아도 OrderExpirationService의 row 락과 상태 확인으로 한 번만 처리된다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "kift.order.expiration.enabled", havingValue = "true", matchIfMissing = true)
public class OrderExpirationScheduler {

    static final int BATCH_SIZE = 100;

    private final OrderRepository orderRepository;
    private final OrderExpirationService orderExpirationService;

    @Scheduled(fixedDelayString = "${kift.order.expire-check-interval:30s}")
    public void expireOverdueOrders() {
        LocalDateTime threshold = LocalDateTime.now();
        List<Long> orderIds = orderRepository.findIdsToExpire(OrderStatus.PENDING, threshold, Limit.of(BATCH_SIZE));

        int expired = 0;
        for (Long orderId : orderIds) {
            try {
                // 다른 빈을 거쳐 호출해야 주문마다 @Transactional이 적용된다.
                if (orderExpirationService.expire(orderId, threshold).isPresent()) {
                    expired++;
                }
            } catch (Exception e) {
                // 한 주문이 실패해도 나머지는 계속 처리한다. 실패한 주문은 다음 주기에 다시 시도된다.
                log.error("주문 만료 처리 실패 orderId={}", orderId, e);
            }
        }

        if (expired > 0) {
            log.info("만료 주문 {}건 처리, 재고 복구 (조회 {}건)", expired, orderIds.size());
        }
    }
}
