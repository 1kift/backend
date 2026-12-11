package io.github.kift.server.api.event.dto;

import java.time.LocalDateTime;

/**
 * 이벤트 당첨자 한 명. 결제까지 끝낸(PAID) 주문의 회원이다.
 * 내부 PK(userId)와 주문번호는 노출하지 않는다.
 *
 * @param wonAt 주문 생성 시각 (재고 선점에 성공한 시각)
 * @param mine  로그인한 본인이면 true
 */
public record EventWinnerResponse(
        String nickname,
        LocalDateTime wonAt,
        boolean mine
) {
}
