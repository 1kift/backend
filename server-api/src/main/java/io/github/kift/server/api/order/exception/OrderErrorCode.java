package io.github.kift.server.api.order.exception;

import io.github.kift.common.web.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum OrderErrorCode implements ErrorCode {

    EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "이벤트를 찾을 수 없습니다."),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "주문을 찾을 수 없습니다."),
    EVENT_NOT_OPEN(HttpStatus.CONFLICT, "지금은 구매할 수 없는 이벤트입니다."),
    ALREADY_ORDERED(HttpStatus.CONFLICT, "이미 참여한 이벤트입니다."),
    OUT_OF_STOCK(HttpStatus.CONFLICT, "재고가 모두 소진되었습니다."),
    ORDER_LOCK_TIMEOUT(HttpStatus.SERVICE_UNAVAILABLE, "주문 요청이 많아 처리하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    ORDER_RETRY_EXHAUSTED(HttpStatus.SERVICE_UNAVAILABLE, "주문 요청이 많아 처리하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    STOCK_NOT_LOADED(HttpStatus.SERVICE_UNAVAILABLE, "재고 정보가 준비되지 않았습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String message;

    OrderErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public String message() {
        return message;
    }
}
