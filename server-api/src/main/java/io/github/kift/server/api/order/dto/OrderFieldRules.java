package io.github.kift.server.api.order.dto;

/**
 * 주문 필드의 검증 규칙과 메시지를 모두 여기서 관리한다.
 */
public final class OrderFieldRules {

    private OrderFieldRules() {
    }

    // eventId : 구매할 이벤트의 외부 식별자 (UUID)
    public static final String EVENT_ID_REQUIRED = "이벤트 ID는 필수입니다.";

    // page, size : 주문 내역 목록 페이지 (page 는 0부터)
    public static final int DEFAULT_PAGE = 0;
    public static final int DEFAULT_PAGE_SIZE = 10;
    public static final String PAGE_MESSAGE = "페이지 번호는 0 이상이어야 합니다.";
    public static final int PAGE_SIZE_MAX = 100;
    public static final String PAGE_SIZE_MESSAGE = "페이지 크기는 1 이상 100 이하여야 합니다.";
}
