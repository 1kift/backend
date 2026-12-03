package io.github.kift.server.api.event.exception;

import io.github.kift.common.web.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum EventErrorCode implements ErrorCode {

    EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "이벤트를 찾을 수 없습니다."),
    INVALID_EVENT_PERIOD(HttpStatus.BAD_REQUEST, "이벤트 시작 시각은 종료 시각보다 앞서야 합니다."),
    INSUFFICIENT_PRODUCT_STOCK(HttpStatus.CONFLICT, "상품 재고가 부족합니다."),
    EVENT_ALREADY_STARTED(HttpStatus.CONFLICT, "이미 시작한 이벤트입니다.");

    private final HttpStatus status;
    private final String message;

    EventErrorCode(HttpStatus status, String message) {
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
