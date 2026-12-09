package io.github.kift.server.api.order.dto;

/**
 * 주문 필드의 검증 규칙과 메시지를 모두 여기서 관리한다.
 */
public final class OrderFieldRules {

    private OrderFieldRules() {
    }

    // eventId : 구매할 이벤트의 외부 식별자 (UUID)
    public static final String EVENT_ID_REQUIRED = "이벤트 ID는 필수입니다.";
}
