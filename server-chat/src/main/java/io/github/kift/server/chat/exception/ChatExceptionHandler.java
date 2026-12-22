package io.github.kift.server.chat.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;

@Slf4j
@ControllerAdvice
public class ChatExceptionHandler {

    //1. 입력값 검증 실패
    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleValidationException(
            MethodArgumentNotValidException exception) {
        BindingResult bindingResult = exception.getBindingResult();

        String message = "잘못된 채팅 요청입니다.";

        if (bindingResult != null) {
            FieldError fieldError = bindingResult.getFieldError();

            if (fieldError != null && fieldError.getDefaultMessage() != null) {
                message = fieldError.getDefaultMessage();
            }
        }

        return new ChatErrorResponse("VALIDATION_ERROR", message);
    }

    //2. 메시지 데이터 변환 실패
    @MessageExceptionHandler(MessageConversionException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleConversionException(
            MessageConversionException exception) {
        return new ChatErrorResponse("INVALID_MESSAGE_FORMAT", "잘못된 메시지 형식입니다.");
    }

    // 비로그인 사용자의 채팅 전송 (연결은 유지한다)
    @MessageExceptionHandler(ChatUnauthorizedException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleUnauthorizedException(ChatUnauthorizedException exception) {
        return new ChatErrorResponse("UNAUTHORIZED", exception.getMessage());
    }

    // 접속 때 쓴 토큰이 만료된 뒤의 채팅 전송 (연결은 유지한다)
    @MessageExceptionHandler(ChatTokenExpiredException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleTokenExpiredException(ChatTokenExpiredException exception) {
        return new ChatErrorResponse("TOKEN_EXPIRED", exception.getMessage());
    }

    @MessageExceptionHandler(ChatRateLimitedException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleRateLimited(ChatRateLimitedException exception) {
        return new ChatErrorResponse(exception.getCode(), exception.getMessage(),
                exception.getSanctionType(), exception.getExpiresAt());
    }

    @MessageExceptionHandler(ChatRateLimitUnavailableException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleRateLimitUnavailable(ChatRateLimitUnavailableException exception) {
        log.warn("채팅 전송 제한 검사 실패: {}", exception.getCause() == null
                ? "invalid result" : exception.getCause().getClass().getSimpleName());
        return new ChatErrorResponse("CHAT_RATE_LIMIT_UNAVAILABLE", exception.getMessage());
    }

    @MessageExceptionHandler(Exception.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleException(Exception exception) {

        log.error("채팅 메시지 처리 중 오류 발생", exception);

        return new ChatErrorResponse("INTERNAL_ERROR", "서버 오류가 발생했습니다.");
    }

    // Redis 메시지 발행 실패
    @MessageExceptionHandler(ChatPublishException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handlePublishException(
            ChatPublishException exception) {

        log.error("채팅 메시지 발행 오류: {}, 원인: {}",
                exception.getMessage(),
                exception.getCause() == null
                        ? "NONE"
                        : exception.getCause().getClass().getSimpleName()
        );

        return new ChatErrorResponse("CHAT_PUBLISH_FAILED", "채팅 메시지 전송 결과를 확인할 수 없습니다.");
    }

    // Redis 채팅 메시지 저장 실패
    @MessageExceptionHandler(ChatStorageException.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatErrorResponse handleStorageException(
            ChatStorageException exception) {

        log.error("채팅 메시지 저장 오류: {}, 원인: {}",
                exception.getMessage(),
                exception.getCause() == null
                        ? "NONE"
                        : exception.getCause().getClass().getSimpleName()
        );

        return new ChatErrorResponse(
                "CHAT_STORAGE_FAILED",
                "채팅 메시지 저장 결과를 확인할 수 없습니다."
        );
    }
}
