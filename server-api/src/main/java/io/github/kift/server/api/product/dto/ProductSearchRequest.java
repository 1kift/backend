package io.github.kift.server.api.product.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.util.StringUtils;

import static io.github.kift.server.api.product.dto.ProductFieldRules.*;

/**
 * 관리자 상품 목록 조회 조건. 쿼리 파라미터(?keyword=&includeDeleted=&page=&size=)를 @ModelAttribute 로 바인딩한다.
 *
 * 파라미터는 생략할 수 있어서 래퍼 타입으로 받고, 기본값과 검색어 정규화는 생성자에서 처리한다.
 * 바인딩 시 생성자가 먼저 실행되고 검증은 그 뒤에 일어나므로, 정규화된 값이 검증된다.
 */
public record ProductSearchRequest(

        // 앞뒤 공백을 제거하고, 비어 있으면 null(전체 조회)로 본다.
        @Size(max = KEYWORD_MAX, message = KEYWORD_MESSAGE)
        String keyword,

        Boolean includeDeleted,

        @Min(value = 0, message = PAGE_MESSAGE)
        Integer page,

        @Min(value = 1, message = PAGE_SIZE_MESSAGE)
        @Max(value = PAGE_SIZE_MAX, message = PAGE_SIZE_MESSAGE)
        Integer size
) {

    public ProductSearchRequest {
        keyword = StringUtils.hasText(keyword) ? keyword.strip() : null;
        includeDeleted = includeDeleted != null && includeDeleted;
        page = page == null ? DEFAULT_PAGE : page;
        size = size == null ? DEFAULT_PAGE_SIZE : size;
    }
}
