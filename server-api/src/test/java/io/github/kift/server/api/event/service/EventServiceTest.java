package io.github.kift.server.api.event.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.ErrorCode;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.entity.EventStatus;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.event.dto.EventCreateRequest;
import io.github.kift.server.api.event.dto.EventResponse;
import io.github.kift.server.api.event.exception.EventErrorCode;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class EventServiceTest {

    private static final String PRODUCT_CODE = "A001";
    private static final LocalDateTime OPEN_AT = LocalDateTime.of(2026, 12, 10, 10, 0);
    private static final LocalDateTime CLOSE_AT = LocalDateTime.of(2026, 12, 10, 12, 0);

    @Mock EventRepository eventRepository;
    @Mock ProductRepository productRepository;
    @InjectMocks EventService eventService;

    // ---------- 생성 ----------

    @Test
    void 생성_시_시작_시각이_종료_시각보다_늦으면_INVALID_EVENT_PERIOD() {
        EventCreateRequest request = createRequest(3, CLOSE_AT, OPEN_AT);

        assertErrorCode(() -> eventService.create(request), EventErrorCode.INVALID_EVENT_PERIOD);
        verify(productRepository, never()).findForUpdateByCodeAndDeletedFalse(anyString());
    }

    @Test
    void 생성_시_시작_시각과_종료_시각이_같으면_INVALID_EVENT_PERIOD() {
        EventCreateRequest request = createRequest(3, OPEN_AT, OPEN_AT);

        assertErrorCode(() -> eventService.create(request), EventErrorCode.INVALID_EVENT_PERIOD);
    }

    @Test
    void 생성_시_상품이_없거나_삭제됐으면_PRODUCT_NOT_FOUND() {
        given(productRepository.findForUpdateByCodeAndDeletedFalse(PRODUCT_CODE)).willReturn(Optional.empty());

        assertErrorCode(() -> eventService.create(createRequest(3)), ProductErrorCode.PRODUCT_NOT_FOUND);
        verify(eventRepository, never()).save(any());
    }

    @Test
    void 생성_시_이벤트_재고가_상품_재고보다_많으면_INSUFFICIENT_PRODUCT_STOCK_이고_상품_재고는_그대로다() {
        ProductEntity product = product(10);
        given(productRepository.findForUpdateByCodeAndDeletedFalse(PRODUCT_CODE)).willReturn(Optional.of(product));

        assertErrorCode(() -> eventService.create(createRequest(11)), EventErrorCode.INSUFFICIENT_PRODUCT_STOCK);
        assertThat(product.getStock()).isEqualTo(10);
        verify(eventRepository, never()).save(any());
    }

    @Test
    void 생성_시_상품_재고를_전부_배정할_수_있다() {
        ProductEntity product = product(10);
        given(productRepository.findForUpdateByCodeAndDeletedFalse(PRODUCT_CODE)).willReturn(Optional.of(product));
        given(eventRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));

        eventService.create(createRequest(10));

        assertThat(product.getStock()).isZero();
    }

    @Test
    void 생성하면_상품_재고를_이벤트_재고만큼_줄이고_이벤트를_응답한다() {
        ProductEntity product = product(10);
        given(productRepository.findForUpdateByCodeAndDeletedFalse(PRODUCT_CODE)).willReturn(Optional.of(product));
        given(eventRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));

        EventResponse response = eventService.create(createRequest(3));

        assertThat(product.getStock()).isEqualTo(7);
        assertThat(response.eventId()).isNotBlank();
        assertThat(response.productCode()).isEqualTo(PRODUCT_CODE);
        assertThat(response.productName()).isEqualTo("커피 기프티콘");
        assertThat(response.price()).isEqualTo(3000);
        assertThat(response.totalStock()).isEqualTo(3);
        assertThat(response.remainingStock()).isEqualTo(3);
        assertThat(response.openAt()).isEqualTo(OPEN_AT);
        assertThat(response.closeAt()).isEqualTo(CLOSE_AT);
        assertThat(response.status()).isEqualTo(EventStatus.OPEN);
        verify(eventRepository).save(any(EventEntity.class));
    }

    // ---------- helpers ----------

    private static ProductEntity product(int stock) {
        return ProductEntity.create(PRODUCT_CODE, "커피 기프티콘", 5000, stock);
    }

    private static EventCreateRequest createRequest(int stock) {
        return createRequest(stock, OPEN_AT, CLOSE_AT);
    }

    private static EventCreateRequest createRequest(int stock, LocalDateTime openAt, LocalDateTime closeAt) {
        return new EventCreateRequest(PRODUCT_CODE, 3000, stock, openAt, closeAt);
    }

    private void assertErrorCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
