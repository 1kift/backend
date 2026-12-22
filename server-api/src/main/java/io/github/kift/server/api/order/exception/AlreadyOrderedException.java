package io.github.kift.server.api.order.exception;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.dto.ExistingOrderResponse;
import lombok.Getter;

/**
 * ALREADY_ORDERED에 이미 있는 주문 정보를 붙인 예외. OrderExceptionHandler가 409 응답의 data로 내려 준다.
 *
 * <p>코드는 ALREADY_ORDERED 그대로 두고, 메시지만 기존 주문 상태에 맞게 바꾼다.
 */
@Getter
public class AlreadyOrderedException extends BusinessException {

    private final ExistingOrderResponse existingOrder;

    public AlreadyOrderedException(ExistingOrderResponse existingOrder) {
        super(OrderErrorCode.ALREADY_ORDERED, messageOf(existingOrder));
        this.existingOrder = existingOrder;
    }

    private static String messageOf(ExistingOrderResponse existingOrder) {
        return switch (existingOrder.displayStatus()) {
            case AWAITING_PAYMENT -> "결제를 기다리는 주문이 있습니다. 결제를 이어서 진행해 주세요.";
            case EXPIRED, REFUNDED -> "이전 주문의 결제 기한이 지나 만료 처리 중입니다. 잠시 후 다시 시도해 주세요.";
            case PAID -> OrderErrorCode.ALREADY_ORDERED.message();
        };
    }
}
