package io.github.kift.server.api.event.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.ErrorCode;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.entity.EventStatus;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.event.dto.EventCreateRequest;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.server.api.event.dto.EventResponse;
import io.github.kift.server.api.event.dto.EventSearchRequest;
import io.github.kift.server.api.event.dto.EventSummaryResponse;
import io.github.kift.server.api.event.dto.EventUpdateRequest;
import io.github.kift.server.api.event.exception.EventErrorCode;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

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

    // ---------- 수정 ----------
    // 상품 A(id 1): 배정 후 남은 재고 7, 이벤트 재고 3 / 상품 B(id 2): 재고 5

    @Test
    void 수정_시_이벤트가_없으면_EVENT_NOT_FOUND() {
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.empty());

        assertErrorCode(() -> eventService.update(EVENT_ID, updateRequest(PRODUCT_CODE, 3)), EventErrorCode.EVENT_NOT_FOUND);
    }

    @Test
    void 수정_시_이미_시작한_이벤트면_EVENT_ALREADY_STARTED_이고_값은_그대로다() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = EventEntity.create(1L, 3000, 3, now.minusMinutes(1), now.plusHours(1));
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(event));

        assertErrorCode(() -> eventService.update(EVENT_ID, updateRequest(PRODUCT_CODE, 5)), EventErrorCode.EVENT_ALREADY_STARTED);
        assertThat(event.getTotalStock()).isEqualTo(3);
        verify(productRepository, never()).findForUpdateById(any());
    }

    @Test
    void 수정_시_기간이_잘못되면_INVALID_EVENT_PERIOD() {
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(notStartedEvent(1L, 3)));
        EventUpdateRequest request = new EventUpdateRequest(PRODUCT_CODE, 3000, 3, FUTURE_CLOSE_AT, FUTURE_OPEN_AT);

        assertErrorCode(() -> eventService.update(EVENT_ID, request), EventErrorCode.INVALID_EVENT_PERIOD);
    }

    @Test
    void 수정_시_상품이_없거나_삭제됐으면_PRODUCT_NOT_FOUND() {
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(notStartedEvent(1L, 3)));
        given(productRepository.findIdByCodeAndDeletedFalse("B001")).willReturn(Optional.empty());

        assertErrorCode(() -> eventService.update(EVENT_ID, updateRequest("B001", 3)), ProductErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void 같은_상품으로_재고를_늘리면_차이만큼_상품_재고가_줄어든다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        givenSameProduct(event, productA);

        EventResponse response = eventService.update(EVENT_ID, updateRequest(PRODUCT_CODE, 5));

        assertThat(productA.getStock()).isEqualTo(5);
        assertThat(event.getTotalStock()).isEqualTo(5);
        assertThat(event.getRemainingStock()).isEqualTo(5);
        assertThat(response.totalStock()).isEqualTo(5);
    }

    @Test
    void 같은_상품으로_재고를_줄이면_차이만큼_상품_재고가_돌아온다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        givenSameProduct(event, productA);

        eventService.update(EVENT_ID, updateRequest(PRODUCT_CODE, 1));

        assertThat(productA.getStock()).isEqualTo(9);
        assertThat(event.getTotalStock()).isEqualTo(1);
    }

    @Test
    void 같은_상품이면_기존_배정분까지_합쳐서_재고를_쓸_수_있다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        givenSameProduct(event, productA);

        eventService.update(EVENT_ID, updateRequest(PRODUCT_CODE, 10));

        assertThat(productA.getStock()).isZero();
    }

    @Test
    void 같은_상품으로_기존_배정분을_합쳐도_모자라면_INSUFFICIENT_PRODUCT_STOCK_이고_값은_그대로다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        givenSameProduct(event, productA);

        assertErrorCode(() -> eventService.update(EVENT_ID, updateRequest(PRODUCT_CODE, 11)),
                EventErrorCode.INSUFFICIENT_PRODUCT_STOCK);
        assertThat(productA.getStock()).isEqualTo(7);
        assertThat(event.getTotalStock()).isEqualTo(3);
    }

    @Test
    void 상품을_바꾸면_기존_상품에_재고를_돌려주고_새_상품에서_뺀다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        ProductEntity productB = product(2L, "B001", 5);
        givenProductChange(event, productA, productB);

        EventResponse response = eventService.update(EVENT_ID, updateRequest("B001", 4));

        assertThat(productA.getStock()).isEqualTo(10);
        assertThat(productB.getStock()).isEqualTo(1);
        assertThat(event.getProductId()).isEqualTo(2L);
        assertThat(event.getTotalStock()).isEqualTo(4);
        assertThat(response.productCode()).isEqualTo("B001");
    }

    @Test
    void 상품을_바꿀_때_새_상품_재고가_모자라면_INSUFFICIENT_PRODUCT_STOCK_이고_값은_그대로다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        ProductEntity productB = product(2L, "B001", 5);
        givenProductChange(event, productA, productB);

        assertErrorCode(() -> eventService.update(EVENT_ID, updateRequest("B001", 6)),
                EventErrorCode.INSUFFICIENT_PRODUCT_STOCK);
        assertThat(productA.getStock()).isEqualTo(7);
        assertThat(productB.getStock()).isEqualTo(5);
        assertThat(event.getProductId()).isEqualTo(1L);
    }

    @Test
    void 상품을_바꿀_때_락을_잡는_사이_새_상품이_삭제됐으면_PRODUCT_NOT_FOUND() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        ProductEntity productB = product(2L, "B001", 5);
        productB.delete();
        givenProductChange(event, productA, productB);

        assertErrorCode(() -> eventService.update(EVENT_ID, updateRequest("B001", 1)), ProductErrorCode.PRODUCT_NOT_FOUND);
        assertThat(productA.getStock()).isEqualTo(7);
    }

    @Test
    void 상품을_바꿀_때_상품_락은_id_오름차순으로_잡는다() {
        // 기존 상품 id 가 더 크면 새 상품(id 1)부터 락을 잡아야 한다.
        EventEntity event = notStartedEvent(2L, 3);
        ProductEntity oldProduct = product(2L, "B001", 5);
        ProductEntity newProduct = product(1L, PRODUCT_CODE, 7);
        givenProductChange(event, oldProduct, newProduct);

        eventService.update(EVENT_ID, updateRequest(PRODUCT_CODE, 1));

        var order = inOrder(productRepository);
        order.verify(productRepository).findForUpdateById(1L);
        order.verify(productRepository).findForUpdateById(2L);
    }

    // ---------- 삭제 ----------

    @Test
    void 삭제_시_이벤트가_없으면_EVENT_NOT_FOUND() {
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.empty());

        assertErrorCode(() -> eventService.delete(EVENT_ID), EventErrorCode.EVENT_NOT_FOUND);
    }

    @Test
    void 삭제_시_이미_시작한_이벤트면_EVENT_ALREADY_STARTED_이고_지우지_않는다() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity event = EventEntity.create(1L, 3000, 3, now.minusMinutes(1), now.plusHours(1));
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(event));

        assertErrorCode(() -> eventService.delete(EVENT_ID), EventErrorCode.EVENT_ALREADY_STARTED);
        verify(productRepository, never()).findForUpdateById(any());
        verify(eventRepository, never()).delete(any());
    }

    @Test
    void 삭제하면_배정했던_재고를_상품에_돌려주고_이벤트를_지운다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(event));
        given(productRepository.findForUpdateById(1L)).willReturn(Optional.of(productA));

        eventService.delete(EVENT_ID);

        assertThat(productA.getStock()).isEqualTo(10);
        verify(eventRepository).delete(event);
    }

    @Test
    void 삭제_시_상품이_삭제된_상태여도_재고는_돌려준다() {
        EventEntity event = notStartedEvent(1L, 3);
        ProductEntity productA = product(1L, PRODUCT_CODE, 7);
        productA.delete();
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(event));
        given(productRepository.findForUpdateById(1L)).willReturn(Optional.of(productA));

        eventService.delete(EVENT_ID);

        assertThat(productA.getStock()).isEqualTo(10);
        verify(eventRepository).delete(event);
    }

    // ---------- 조회 ----------

    @Test
    void 목록_조회는_시작_시각_순으로_페이지를_조회한다() {
        given(eventRepository.findAll(any(Pageable.class))).willReturn(Page.empty());

        eventService.search(new EventSearchRequest(null, null));

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(eventRepository).findAll(pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isZero();
        assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
        assertThat(pageable.getValue().getSort())
                .isEqualTo(Sort.by(Sort.Direction.ASC, "openAt").and(Sort.by(Sort.Direction.ASC, "id")));
    }

    @Test
    void 목록_조회는_상품과_수량_정보_없이_이벤트를_돌려준다() {
        EventEntity first = notStartedEvent(1L, 3);
        EventEntity second = notStartedEvent(2L, 2);
        PageRequest request = PageRequest.of(0, 2);
        given(eventRepository.findAll(any(Pageable.class)))
                .willReturn(new PageImpl<>(List.of(first, second), request, 5));

        PageResponse<EventSummaryResponse> response = eventService.search(new EventSearchRequest(0, 2));

        assertThat(response.content()).extracting(EventSummaryResponse::eventId)
                .containsExactly(first.getEventId(), second.getEventId());
        assertThat(response.content().getFirst().price()).isEqualTo(3000);
        assertThat(response.totalElements()).isEqualTo(5);
        assertThat(response.hasNext()).isTrue();
        verifyNoInteractions(productRepository);
    }

    @Test
    void 단건_조회_시_이벤트가_없으면_EVENT_NOT_FOUND() {
        given(eventRepository.findByEventId(EVENT_ID)).willReturn(Optional.empty());

        assertErrorCode(() -> eventService.get(EVENT_ID), EventErrorCode.EVENT_NOT_FOUND);
    }

    @Test
    void 단건_조회하면_이벤트와_상품_정보를_돌려준다() {
        EventEntity event = notStartedEvent(1L, 3);
        given(eventRepository.findByEventId(EVENT_ID)).willReturn(Optional.of(event));
        given(productRepository.findById(1L)).willReturn(Optional.of(product(1L, PRODUCT_CODE, 7)));

        EventResponse response = eventService.get(EVENT_ID);

        assertThat(response.eventId()).isEqualTo(event.getEventId());
        assertThat(response.productCode()).isEqualTo(PRODUCT_CODE);
        assertThat(response.totalStock()).isEqualTo(3);
    }

    @Test
    void 다음_이벤트_조회는_진행_중인_이벤트를_우선한다() {
        LocalDateTime now = LocalDateTime.now();
        EventEntity ongoing = EventEntity.create(1L, 3000, 3, now.minusMinutes(10), now.plusMinutes(50));
        given(eventRepository.findFirstByStatusAndOpenAtLessThanEqualAndCloseAtAfterOrderByOpenAtAsc(
                eq(EventStatus.OPEN), any(), any())).willReturn(Optional.of(ongoing));

        EventSummaryResponse response = eventService.getUpcoming();

        assertThat(response.eventId()).isEqualTo(ongoing.getEventId());
        verify(eventRepository, never()).findFirstByStatusAndOpenAtAfterOrderByOpenAtAsc(any(), any());
        verifyNoInteractions(productRepository);
    }

    @Test
    void 진행_중인_이벤트가_없으면_가장_빨리_시작하는_이벤트를_돌려준다() {
        EventEntity next = notStartedEvent(1L, 3);
        given(eventRepository.findFirstByStatusAndOpenAtLessThanEqualAndCloseAtAfterOrderByOpenAtAsc(
                eq(EventStatus.OPEN), any(), any())).willReturn(Optional.empty());
        given(eventRepository.findFirstByStatusAndOpenAtAfterOrderByOpenAtAsc(eq(EventStatus.OPEN), any()))
                .willReturn(Optional.of(next));

        EventSummaryResponse response = eventService.getUpcoming();

        assertThat(response.eventId()).isEqualTo(next.getEventId());
    }

    @Test
    void 진행_중이거나_시작_전인_이벤트가_없으면_null() {
        given(eventRepository.findFirstByStatusAndOpenAtLessThanEqualAndCloseAtAfterOrderByOpenAtAsc(
                eq(EventStatus.OPEN), any(), any())).willReturn(Optional.empty());
        given(eventRepository.findFirstByStatusAndOpenAtAfterOrderByOpenAtAsc(eq(EventStatus.OPEN), any()))
                .willReturn(Optional.empty());

        assertThat(eventService.getUpcoming()).isNull();
    }

    // ---------- helpers ----------

    private static final String EVENT_ID = "6f1c2b9a-0000-4000-8000-000000000001";
    private static final LocalDateTime FUTURE_OPEN_AT = LocalDateTime.now().plusDays(1);
    private static final LocalDateTime FUTURE_CLOSE_AT = FUTURE_OPEN_AT.plusHours(2);

    private static ProductEntity product(int stock) {
        return ProductEntity.create(PRODUCT_CODE, "커피 기프티콘", 5000, stock);
    }

    private static ProductEntity product(Long id, String code, int stock) {
        ProductEntity product = ProductEntity.create(code, "상품 " + code, 5000, stock);
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private static EventEntity notStartedEvent(Long productId, int stock) {
        return EventEntity.create(productId, 3000, stock, FUTURE_OPEN_AT, FUTURE_CLOSE_AT);
    }

    private static EventUpdateRequest updateRequest(String productCode, int stock) {
        return new EventUpdateRequest(productCode, 3000, stock, FUTURE_OPEN_AT, FUTURE_CLOSE_AT);
    }

    private void givenSameProduct(EventEntity event, ProductEntity product) {
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(event));
        given(productRepository.findIdByCodeAndDeletedFalse(product.getCode())).willReturn(Optional.of(product.getId()));
        given(productRepository.findForUpdateById(product.getId())).willReturn(Optional.of(product));
    }

    private void givenProductChange(EventEntity event, ProductEntity oldProduct, ProductEntity newProduct) {
        given(eventRepository.findForUpdateByEventId(EVENT_ID)).willReturn(Optional.of(event));
        given(productRepository.findIdByCodeAndDeletedFalse(newProduct.getCode())).willReturn(Optional.of(newProduct.getId()));
        given(productRepository.findForUpdateById(oldProduct.getId())).willReturn(Optional.of(oldProduct));
        given(productRepository.findForUpdateById(newProduct.getId())).willReturn(Optional.of(newProduct));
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
