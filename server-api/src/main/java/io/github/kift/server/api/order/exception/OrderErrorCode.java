package io.github.kift.server.api.order.exception;

import io.github.kift.common.web.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum OrderErrorCode implements ErrorCode {

    EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "이벤트를 찾을 수 없습니다."),
    EVENT_NOT_OPEN(HttpStatus.CONFLICT, "지금은 구매할 수 없는 이벤트입니다."),
    OUT_OF_STOCK(HttpStatus.CONFLICT, "재고가 모두 소진되었습니다.");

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
