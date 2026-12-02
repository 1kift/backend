package io.github.kift.server.api.product.exception;

import io.github.kift.common.web.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum ProductErrorCode implements ErrorCode {

    DUPLICATE_PRODUCT_CODE(HttpStatus.CONFLICT, "이미 사용 중인 상품 코드입니다."),
    INVALID_PRICE(HttpStatus.BAD_REQUEST, "판매가는 정가보다 클 수 없습니다."),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "상품을 찾을 수 없습니다."),
    PRODUCT_NOT_DELETED(HttpStatus.CONFLICT, "삭제된 상품이 아닙니다.");

    private final HttpStatus status;
    private final String message;

    ProductErrorCode(HttpStatus status, String message) {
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
