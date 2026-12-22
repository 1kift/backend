package io.github.kift.server.api.order.dto;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.server.api.order.history.OrderDisplayStatus;
import io.github.kift.server.api.order.history.OrderHistoryView;

import java.time.LocalDateTime;
import java.util.List;

/**
 * ALREADY_ORDERED(409) 응답의 data. 같은 계정이 이 이벤트에 이미 갖고 있는 유효한 주문(PENDING, PAID)이다.
 *
 * <p>다른 PC에서 주문만 해 두고 결제하지 않은 사람이 여기로 들어오면, 프론트는 orderNo로
 * 주문 확인 화면(GET /api/v1/orders/{orderNo}/checkout)에 보내 결제를 이어 가게 한다.
 *
 * @param displayStatus AWAITING_PAYMENT(결제하기 가능), PAID(이미 구매함),
 *                      EXPIRED(결제 기한은 지났지만 스케줄러가 아직 만료 처리하지 않음 → 잠시 뒤 다시 주문 가능)
 * @param expiredAt     결제 기한. displayStatus가 AWAITING_PAYMENT일 때 남은 시간을 보여 준다.
 */
public record ExistingOrderResponse(
        String orderNo,
        OrderDisplayStatus displayStatus,
        boolean payable,
        LocalDateTime expiredAt
) {

    public static ExistingOrderResponse of(OrderEntity order, LocalDateTime now) {
        // 결제 내역은 읽지 않는다. 결제하기 가능 여부는 주문 상태와 만료 시각만으로 정해진다.
        // 기한이 지난 PENDING에 자동 환불된 결제가 있으면 내역 화면은 REFUNDED로 보이지만 여기서는 EXPIRED다.
        // 둘 다 "곧 만료 처리되고 다시 주문할 수 있다"는 뜻이라 이 응답에서는 구분하지 않는다.
        OrderHistoryView view = OrderHistoryView.of(order, List.of(), now);
        return new ExistingOrderResponse(order.getOrderNo(), view.displayStatus(), view.payable(), order.getExpiredAt());
    }
}
