package io.github.kift.server.api.order.exception;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.common.web.response.ErrorResponse;
import io.github.kift.server.api.order.dto.ExistingOrderResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 주문 고유 예외 응답. GlobalExceptionHandler의 BusinessException 처리보다 먼저 잡도록 우선순위를 높인다.
 *
 * <pre>
 * 409 { "success": false,
 *       "data":  { "orderNo": ..., "displayStatus": ..., "payable": ..., "expiredAt": ... },
 *       "error": { "code": "ALREADY_ORDERED", "message": ... } }
 * </pre>
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OrderExceptionHandler {

    @ExceptionHandler(AlreadyOrderedException.class)
    public ResponseEntity<ApiResponse<ExistingOrderResponse>> handleAlreadyOrdered(AlreadyOrderedException e) {
        ErrorResponse error = ErrorResponse.of(e.getErrorCode(), e.getMessage());
        return ResponseEntity.status(e.getErrorCode().status())
                .body(ApiResponse.fail(e.getExistingOrder(), error));
    }
}
