package io.github.kift.common.web.response;

import io.github.kift.common.web.exception.ErrorCode;

import java.util.List;

public record ErrorResponse(String code, String message, List<FieldError> errors) {

    public static ErrorResponse of(ErrorCode errorCode) {
        return new ErrorResponse(errorCode.code(), errorCode.message(), List.of());
    }

    public static ErrorResponse of(ErrorCode errorCode, String message) {
        return new ErrorResponse(errorCode.code(), message, List.of());
    }

    public static ErrorResponse of(ErrorCode errorCode, List<FieldError> errors) {
        return new ErrorResponse(errorCode.code(), errorCode.message(), errors);
    }

    public record FieldError(String field, String reason) {
    }
}
