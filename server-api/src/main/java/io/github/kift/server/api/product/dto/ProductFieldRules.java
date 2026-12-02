package io.github.kift.server.api.product.dto;

/**
 * 상품 필드의 검증 규칙과 메시지를 모두 여기서 관리한다.
 * 요청 DTO(ProductCreateRequest, ProductUpdateRequest)와 경로 변수/쿼리 파라미터(ProductController)가 같은 규칙을 쓴다.
 * 길이는 ProductEntity 컬럼 정의에 맞춘다.
 */
public final class ProductFieldRules {

    private ProductFieldRules() {
    }

    // code : VARCHAR(20), 외부 식별자로 URL 경로에 쓰이므로 영문 대문자/숫자/하이픈만 허용한다.
    public static final String CODE_REQUIRED = "상품 코드는 필수입니다.";
    public static final String CODE_REGEX = "^[A-Z0-9-]{1,20}$";
    public static final String CODE_MESSAGE = "상품 코드는 영문 대문자, 숫자, 하이픈으로 20자 이하여야 합니다.";

    // name : VARCHAR(20)
    public static final String NAME_REQUIRED = "상품명은 필수입니다.";
    public static final int NAME_MAX = 20;
    public static final String NAME_MESSAGE = "상품명은 20자 이하여야 합니다.";

    // originalPrice : 0 이상
    public static final String ORIGINAL_PRICE_REQUIRED = "정가는 필수입니다.";
    public static final String ORIGINAL_PRICE_MESSAGE = "정가는 0 이상이어야 합니다.";

    // sellPrice : 0 이상 (정가보다 클 수 없다는 규칙은 ProductService 에서 검사한다)
    public static final String SELL_PRICE_REQUIRED = "판매가는 필수입니다.";
    public static final String SELL_PRICE_MESSAGE = "판매가는 0 이상이어야 합니다.";

    // stock : 0 이상
    public static final String STOCK_REQUIRED = "재고는 필수입니다.";
    public static final String STOCK_MESSAGE = "재고는 0 이상이어야 합니다.";

    // 목록 조회 : keyword 는 상품명/코드 검색어라 컬럼 길이(20)를 넘을 필요가 없다.
    public static final int KEYWORD_MAX = 20;
    public static final String KEYWORD_MESSAGE = "검색어는 20자 이하여야 합니다.";

    // 목록 조회 : page 는 0부터, size 는 1~100. 값이 없으면 기본값을 쓴다.
    public static final int DEFAULT_PAGE = 0;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final String PAGE_MESSAGE = "페이지 번호는 0 이상이어야 합니다.";
    public static final int PAGE_SIZE_MAX = 100;
    public static final String PAGE_SIZE_MESSAGE = "페이지 크기는 1 이상 100 이하여야 합니다.";
}
