package io.github.kift.server.api.event.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import static io.github.kift.server.api.event.dto.EventFieldRules.*;

/**
 * 이벤트 목록 조회 조건. 쿼리 파라미터(?page=&size=)를 @ModelAttribute 로 바인딩한다.
 * 메인 페이지와 관리자 페이지가 같이 쓰며, 종료된 이벤트를 포함한 전체 이벤트를 조회한다.
 *
 * 파라미터는 생략할 수 있어서 래퍼 타입으로 받고, 기본값은 생성자에서 채운다.
 */
public record EventSearchRequest(

        @Min(value = 0, message = PAGE_MESSAGE)
        Integer page,

        @Min(value = 1, message = PAGE_SIZE_MESSAGE)
        @Max(value = PAGE_SIZE_MAX, message = PAGE_SIZE_MESSAGE)
        Integer size
) {

    public EventSearchRequest {
        page = page == null ? DEFAULT_PAGE : page;
        size = size == null ? DEFAULT_PAGE_SIZE : size;
    }
}
