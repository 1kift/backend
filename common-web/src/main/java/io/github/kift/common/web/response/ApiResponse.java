package io.github.kift.common.web.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 모든 REST API 의 공통 응답 포맷. null 인 필드는 JSON 에서 생략된다.
 * <pre>
 * 성공:          { "success": true,  "data": {...} }
 * 성공 + 메시지: { "success": true,  "data": {...}, "message": "..." }
 * 실패:          { "success": false, "error": { "code": ..., "message": ..., "errors": [...] } }
 * 실패 + 데이터: { "success": false, "data": {...}, "error": {...} }
 * </pre>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(boolean success, T data, String message, ErrorResponse error) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null, null);
    }

    public static <T> ApiResponse<T> ok(T data, String message) {
        return new ApiResponse<>(true, data, message, null);
    }

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(true, null, null, null);
    }

    public static ApiResponse<Void> fail(ErrorResponse error) {
        return new ApiResponse<>(false, null, null, error);
    }

    /** 실패했지만 클라이언트가 다음 동작을 고르는 데 필요한 정보가 있을 때 (예: 이미 있는 주문의 orderNo). */
    public static <T> ApiResponse<T> fail(T data, ErrorResponse error) {
        return new ApiResponse<>(false, data, null, error);
    }
}
