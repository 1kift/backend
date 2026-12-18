package io.github.kift.server.api.order.service;

import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 유니크 제약 위반 중에서 uk_orders_user_active_event만 ALREADY_ORDERED로 바꾸는지 확인한다. DB 없이 돈다.
 */
class OrderServiceDuplicateTest {

    @Test
    void MySQL처럼_테이블_이름이_붙은_제약_이름도_중복_주문으로_본다() {
        assertThat(OrderService.isActiveOrderDuplicate(violation("orders.uk_orders_user_active_event"))).isTrue();
        assertThat(OrderService.isActiveOrderDuplicate(violation("uk_orders_user_active_event"))).isTrue();
        assertThat(OrderService.isActiveOrderDuplicate(violation("UK_ORDERS_USER_ACTIVE_EVENT"))).isTrue();
    }

    @Test
    void 다른_제약_위반은_중복_주문으로_보지_않는다() {
        assertThat(OrderService.isActiveOrderDuplicate(violation("orders.UK_order_no"))).isFalse();
        assertThat(OrderService.isActiveOrderDuplicate(violation(null))).isFalse();
        assertThat(OrderService.isActiveOrderDuplicate(new DataIntegrityViolationException("no cause"))).isFalse();
    }

    private static DataIntegrityViolationException violation(String constraintName) {
        ConstraintViolationException cause = new ConstraintViolationException(
                "duplicate", new SQLException("Duplicate entry", "23000", 1062), "insert into orders ...",
                ConstraintKind.UNIQUE, constraintName);
        return new DataIntegrityViolationException("could not execute statement", cause);
    }
}
