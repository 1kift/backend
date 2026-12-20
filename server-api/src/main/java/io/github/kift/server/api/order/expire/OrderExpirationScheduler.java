package io.github.kift.server.api.order.expire;

import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.order.redis.RedisStockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 만료 시각에서 30초가 더 지난 PENDING 주문을 주기적으로 EXPIRED로 바꾸고 재고를 되돌린다.
 *
 * <p>kift.order.expiration.enabled=false면 빈이 등록되지 않는다 (테스트에서 끈다).
 * 서버 여러 대에서 각각 돌아도 OrderExpirationService의 row 락과 상태 확인으로 한 번만 처리된다.
 * 4단계 Redis 재고(kift.order.redis-stock.enabled=true)를 쓰면 DB 커밋 뒤 Redis 재고도 되돌리고 참여자 SET에서 뺀다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "kift.order.expiration.enabled", havingValue = "true", matchIfMissing = true)
public class OrderExpirationScheduler {

    static final int BATCH_SIZE = 100;
    // 기한 안에 승인된 결제가 결제 확인 API나 웹훅으로 들어올 시간. 새 결제는 만료 시각부터 바로 막힌다 (PaymentService.prepare).
    static final int GRACE_SECONDS = 30;

    private final OrderRepository orderRepository;
    private final OrderExpirationService orderExpirationService;
    // redis-stock.enabled=true일 때만 빈이 있다.
    private final ObjectProvider<RedisStockService> redisStockService;

    @Scheduled(fixedDelayString = "${kift.order.expire-check-interval:30s}")
    public void expireOverdueOrders() {
        LocalDateTime threshold = LocalDateTime.now().minusSeconds(GRACE_SECONDS);
        List<Long> orderIds = orderRepository.findIdsToExpire(OrderStatus.PENDING, threshold, Limit.of(BATCH_SIZE));

        int expired = 0;
        for (Long orderId : orderIds) {
            Optional<RestoredStock> restored;
            try {
                // 다른 빈을 거쳐 호출해야 주문마다 @Transactional이 적용된다. 돌아오면 DB 커밋은 끝나 있다.
                restored = orderExpirationService.expire(orderId, threshold);
            } catch (Exception e) {
                // 한 주문이 실패해도 나머지는 계속 처리한다. 실패한 주문은 다음 주기에 다시 시도된다.
                log.error("주문 만료 처리 실패 orderId={}", orderId, e);
                continue;
            }
            if (restored.isPresent()) {
                expired++;
                restoreRedisStock(restored.get());
            }
        }

        if (expired > 0) {
            log.info("만료 주문 {}건 처리, 재고 복구 (조회 {}건)", expired, orderIds.size());
        }
    }

    /**
     * DB는 이미 되돌렸으므로 다시 시도하지 않는다. 실패하면 Redis 재고가 DB보다 적어져 덜 파는 쪽으로 어긋난다.
     * 참여자 SET에서도 빠지지 않아, 이 계정은 load()로 다시 적재하기 전까지 같은 이벤트에 재주문할 수 없다.
     */
    private void restoreRedisStock(RestoredStock restored) {
        redisStockService.ifAvailable(stockService -> {
            try {
                // 참여자 SET에서도 빼야 이 계정이 같은 이벤트에 다시 주문할 수 있다.
                long result = stockService.release(restored.eventId(), restored.userId(), restored.quantity());
                if (result == RedisStockService.NOT_LOADED) {
                    log.warn("Redis 재고가 적재되지 않아 복구하지 않음 eventId={}", restored.eventId());
                }
            } catch (Exception e) {
                log.warn("Redis 재고 복구 실패 eventId={} userId={} quantity={}", restored.eventId(), restored.userId(), restored.quantity(), e);
            }
        });
    }
}
