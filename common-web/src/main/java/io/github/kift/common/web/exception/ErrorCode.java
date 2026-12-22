package io.github.kift.common.web.exception;

import org.springframework.http.HttpStatus;

/**
 * 에러 코드 규약. 각 서버는 도메인별 enum(예: PaymentErrorCode)으로 이 인터페이스를 구현하고
 * {@link BusinessException} 으로 던지면 GlobalExceptionHandler 가 공통 포맷으로 응답한다.
 */
public interface ErrorCode {

    HttpStatus status();

    String code();

    String message();
}
