package io.github.kift.server.api.event.dto;

/**
 * 이벤트 필드의 검증 규칙과 메시지를 모두 여기서 관리한다.
 * 상품 코드 형식은 ProductFieldRules 의 규칙을 그대로 쓴다.
 */
public final class EventFieldRules {

    private EventFieldRules() {
    }

    // productCode : 이벤트에 사용할 상품의 코드
    public static final String PRODUCT_CODE_REQUIRED = "상품 코드는 필수입니다.";

    // price : 0 이상 (이벤트 판매가)
    public static final String PRICE_REQUIRED = "이벤트 가격은 필수입니다.";
    public static final String PRICE_MESSAGE = "이벤트 가격은 0 이상이어야 합니다.";

    // stock : 1 이상 (상품 재고보다 클 수 없다는 규칙은 EventService 에서 검사한다)
    public static final String STOCK_REQUIRED = "이벤트 재고는 필수입니다.";
    public static final String STOCK_MESSAGE = "이벤트 재고는 1 이상이어야 합니다.";

    // openAt, closeAt : openAt 이 closeAt 보다 앞서야 한다는 규칙은 EventService 에서 검사한다
    public static final String OPEN_AT_REQUIRED = "이벤트 시작 시각은 필수입니다.";
    public static final String CLOSE_AT_REQUIRED = "이벤트 종료 시각은 필수입니다.";

    // 목록 조회 : page 는 0부터, size 는 1~100. 값이 없으면 기본값을 쓴다.
    public static final int DEFAULT_PAGE = 0;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final String PAGE_MESSAGE = "페이지 번호는 0 이상이어야 합니다.";
    public static final int PAGE_SIZE_MAX = 100;
    public static final String PAGE_SIZE_MESSAGE = "페이지 크기는 1 이상 100 이하여야 합니다.";
}
