package io.github.kift.server.api.order.config;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.server.api.order.dto.ExistingOrderResponse;
import io.github.kift.server.api.order.exception.AlreadyOrderedException;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import io.github.kift.server.api.order.facade.SynchronizedOrderFacade;
import io.github.kift.server.api.order.history.OrderDisplayStatus;
import io.github.kift.server.api.order.service.AlreadyOrderedChecker;
import io.github.kift.server.api.order.service.OrderCreator;
import io.github.kift.server.api.order.service.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * kift.order.entry 값에 따라 컨트롤러가 받을 OrderCreator가 맞는 구현에 위임하는지,
 * 잘못된 값이나 필요한 빈이 없을 때 기동이 실패하는지 확인한다. DB/Redis 없이 mock 빈으로 돈다.
 */
class OrderEntryConfigTest {

    private final OrderService orderService = mock(OrderService.class);
    private final SynchronizedOrderFacade synchronizedFacade = mock(SynchronizedOrderFacade.class);
    private final AlreadyOrderedChecker alreadyOrderedChecker = mock(AlreadyOrderedChecker.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(OrderService.class, () -> orderService)
            .withBean(SynchronizedOrderFacade.class, () -> synchronizedFacade)
            .withBean(AlreadyOrderedChecker.class, () -> alreadyOrderedChecker)
            .withUserConfiguration(OrderEntryConfig.class);

    @Test
    void 값이_없으면_OrderService에_위임한다() {
        runner.run(context -> {
            context.getBean(OrderCreator.class).create(1L, "event-1");

            verify(orderService).create(1L, "event-1");
        });
    }

    @Test
    void 이미_주문한_계정이면_위임하지_않고_ALREADY_ORDERED로_끝난다() {
        doThrow(new BusinessException(OrderErrorCode.ALREADY_ORDERED))
                .when(alreadyOrderedChecker).check(1L, "event-1");

        runner.withPropertyValues("kift.order.entry=synchronized").run(context -> {
            assertThatThrownBy(() -> context.getBean(OrderCreator.class).create(1L, "event-1"))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ALREADY_ORDERED));

            verifyNoInteractions(synchronizedFacade, orderService);
        });
    }

    @Test
    void 위임한_쪽이_던진_예외는_기존_주문_정보를_붙여_다시_던진다() {
        BusinessException fromUniqueConstraint = new BusinessException(OrderErrorCode.ALREADY_ORDERED);
        AlreadyOrderedException withInfo = new AlreadyOrderedException(new ExistingOrderResponse(
                "order-1", OrderDisplayStatus.AWAITING_PAYMENT, true, LocalDateTime.now().plusMinutes(1)));
        when(synchronizedFacade.create(1L, "event-1")).thenThrow(fromUniqueConstraint);
        when(alreadyOrderedChecker.withExistingOrder(fromUniqueConstraint, 1L, "event-1")).thenReturn(withInfo);

        runner.withPropertyValues("kift.order.entry=synchronized").run(context ->
                assertThatThrownBy(() -> context.getBean(OrderCreator.class).create(1L, "event-1"))
                        .isSameAs(withInfo));
    }

    @Test
    void 고른_빈을_그대로_등록하지_않고_별도_위임_객체로_노출한다() {
        runner.run(context -> {
            Object entry = context.getBean("orderEntry");

            assertThat(entry).isNotSameAs(orderService);
            assertThat(entry).isNotInstanceOf(OrderService.class);
            // OrderService 타입 주입 후보는 원래 빈 하나뿐이어야 한다.
            assertThat(context.getBeanNamesForType(OrderService.class)).hasSize(1);
        });
    }

    @Test
    void synchronized면_SynchronizedOrderFacade에_위임한다() {
        runner.withPropertyValues("kift.order.entry=synchronized").run(context -> {
            context.getBean(OrderCreator.class).create(1L, "event-1");

            verify(synchronizedFacade).create(1L, "event-1");
        });
    }

    @Test
    void 필요한_빈이_없으면_기동이_실패한다() {
        runner.withPropertyValues("kift.order.entry=redis-lua").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("kift.order.redis-stock.enabled=true");
        });
    }

    @Test
    void 알_수_없는_값이면_기동이_실패한다() {
        runner.withPropertyValues("kift.order.entry=unknown").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("가능한 값");
        });
    }
}
