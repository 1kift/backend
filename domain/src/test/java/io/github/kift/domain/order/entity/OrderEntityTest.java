package io.github.kift.domain.order.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderEntityTest {

    private OrderEntity pendingOrder() {
        return OrderEntity.pending(1L, 1L, 1, 1_000, LocalDateTime.now().plusMinutes(1));
    }

    @Test
    void PENDING_주문은_만료하면_EXPIRED가_된다() {
        OrderEntity order = pendingOrder();

        order.expire();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.EXPIRED);
    }

    @Test
    void PENDING_주문은_결제_완료하면_PAID가_된다() {
        OrderEntity order = pendingOrder();

        order.markPaid();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void activeEventId는_유효한_주문에만_있고_만료되면_비워진다() {
        OrderEntity paid = pendingOrder();
        assertThat(paid.getActiveEventId()).isEqualTo(paid.getEventId());
        paid.markPaid();
        assertThat(paid.getActiveEventId()).isEqualTo(paid.getEventId());

        OrderEntity expired = pendingOrder();
        expired.expire();
        assertThat(expired.getActiveEventId()).isNull();
        assertThat(expired.getEventId()).isEqualTo(1L);
    }

    @Test
    void 유효한_주문_상태는_PENDING과_PAID뿐이다() {
        // 상태를 추가하면 여기서 실패한다. 그 상태가 이벤트 참여 자리를 차지하는지(다시 주문을 막는지) 정하고 고친다.
        assertThat(Arrays.stream(OrderStatus.values()).filter(OrderStatus::isActive))
                .containsExactlyInAnyOrder(OrderStatus.PENDING, OrderStatus.PAID);
    }

    @Test
    void PAID_주문은_만료하거나_다시_결제_완료할_수_없다() {
        OrderEntity order = pendingOrder();
        order.markPaid();

        assertThatThrownBy(order::expire).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(order::markPaid).isInstanceOf(IllegalStateException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void EXPIRED_주문은_결제_완료하거나_다시_만료할_수_없다() {
        OrderEntity order = pendingOrder();
        order.expire();

        assertThatThrownBy(order::markPaid).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(order::expire).isInstanceOf(IllegalStateException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.EXPIRED);
    }
}
