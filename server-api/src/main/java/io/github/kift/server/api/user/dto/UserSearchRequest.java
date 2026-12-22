package io.github.kift.server.api.user.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.util.StringUtils;

import static io.github.kift.server.api.auth.dto.UserFieldRules.*;

/**
 * 관리자 회원 목록 조회 조건. 쿼리 파라미터(?name=&withdrawn=&page=&size=)를 @ModelAttribute 로 바인딩한다.
 *
 * 파라미터는 생략할 수 있어서 래퍼 타입으로 받고, 기본값과 검색어 정규화는 생성자에서 처리한다.
 * 바인딩 시 생성자가 먼저 실행되고 검증은 그 뒤에 일어나므로, 정규화된 값이 검증된다.
 */
public record UserSearchRequest(

        // 앞뒤 공백을 제거하고, 비어 있으면 null(전체 조회)로 본다.
        @Size(max = NAME_MAX, message = SEARCH_NAME_MESSAGE)
        String name,

        // null 이면 전체, true 면 탈퇴 회원만, false 면 활성 회원만. 기본값을 두지 않는다.
        Boolean withdrawn,

        @Min(value = 0, message = PAGE_MESSAGE)
        Integer page,

        @Min(value = 1, message = PAGE_SIZE_MESSAGE)
        @Max(value = PAGE_SIZE_MAX, message = PAGE_SIZE_MESSAGE)
        Integer size
) {

    public UserSearchRequest {
        name = StringUtils.hasText(name) ? name.strip() : null;
        page = page == null ? DEFAULT_PAGE : page;
        size = size == null ? DEFAULT_PAGE_SIZE : size;
    }
}
