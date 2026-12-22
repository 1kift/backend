package io.github.kift.common.web.response;

import java.util.List;

/**
 * 목록 조회의 공통 페이지 응답. page 는 0부터 시작한다.
 * Spring Data 의 Page 를 그대로 직렬화하면 JSON 구조가 Spring 버전에 따라 달라질 수 있어 따로 둔다.
 * common-web 이 spring-data 에 의존하지 않도록 Page 대신 값으로 받는다.
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext
) {

    public static <T> PageResponse<T> of(List<T> content, int page, int size, long totalElements) {
        int totalPages = size == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        boolean hasNext = page + 1 < totalPages;
        return new PageResponse<>(List.copyOf(content), page, size, totalElements, totalPages, hasNext);
    }
}
