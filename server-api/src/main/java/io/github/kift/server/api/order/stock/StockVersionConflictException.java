package io.github.kift.server.api.order.stock;

/**
 * 낙관적 락 충돌: 재고를 읽은 뒤 다른 트랜잭션이 먼저 재고를 바꿨다.
 * 트랜잭션을 롤백시키고 바깥(OptimisticRetryOrderFacade)에 "다시 시도하라"고 알리는 용도다.
 * 사용자에게 그대로 보이는 에러가 아니므로 BusinessException이 아니다.
 */
public class StockVersionConflictException extends RuntimeException {

    public StockVersionConflictException(String eventId) {
        super("재고 버전 충돌: eventId=" + eventId);
    }
}
