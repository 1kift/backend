package io.github.kift.server.api.product.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
import io.github.kift.server.api.product.dto.ProductResponse;
import io.github.kift.server.api.product.dto.ProductUpdateRequest;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    private static final String CODE = "P-001";

    @Mock ProductRepository productRepository;
    @InjectMocks ProductService productService;

    private final ProductCreateRequest createRequest =
            new ProductCreateRequest(CODE, "기프티콘", 1500, 1000, 100);

    private final ProductUpdateRequest updateRequest =
            new ProductUpdateRequest("새 기프티콘", 2000, 1800, 50);

    @Test
    void 등록_시_상품_코드가_중복이면_DUPLICATE_PRODUCT_CODE() {
        given(productRepository.existsByCode(CODE)).willReturn(true);

        assertErrorCode(() -> productService.create(createRequest), ProductErrorCode.DUPLICATE_PRODUCT_CODE);
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void 등록_시_판매가가_정가보다_크면_INVALID_PRICE() {
        ProductCreateRequest request = new ProductCreateRequest(CODE, "기프티콘", 1000, 1500, 100);

        assertErrorCode(() -> productService.create(request), ProductErrorCode.INVALID_PRICE);
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void 동시_등록으로_unique_제약에_걸리면_DUPLICATE_PRODUCT_CODE() {
        given(productRepository.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("dup"));

        assertErrorCode(() -> productService.create(createRequest), ProductErrorCode.DUPLICATE_PRODUCT_CODE);
    }

    @Test
    void 등록하면_저장된_상품을_응답으로_돌려준다() {
        given(productRepository.saveAndFlush(any())).willAnswer(invocation -> invocation.getArgument(0));

        ProductResponse response = productService.create(createRequest);

        assertThat(response).isEqualTo(new ProductResponse(CODE, "기프티콘", 1500, 1000, 100));
        verify(productRepository).saveAndFlush(any());
    }

    @Test
    void 수정_시_상품이_없으면_PRODUCT_NOT_FOUND() {
        given(productRepository.findByCodeAndDeletedFalse(CODE)).willReturn(Optional.empty());

        assertErrorCode(() -> productService.update(CODE, updateRequest), ProductErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void 수정_시_판매가가_정가보다_크면_INVALID_PRICE_이고_값은_그대로다() {
        ProductEntity product = ProductEntity.create(CODE, "기프티콘", 1500, 1000, 100);
        given(productRepository.findByCodeAndDeletedFalse(CODE)).willReturn(Optional.of(product));
        ProductUpdateRequest request = new ProductUpdateRequest("새 이름", 1000, 1500, 50);

        assertErrorCode(() -> productService.update(CODE, request), ProductErrorCode.INVALID_PRICE);
        assertThat(product.getName()).isEqualTo("기프티콘");
        assertThat(product.getSellPrice()).isEqualTo(1000);
    }

    @Test
    void 수정하면_코드는_유지하고_나머지_값을_바꿔_응답한다() {
        ProductEntity product = ProductEntity.create(CODE, "기프티콘", 1500, 1000, 100);
        given(productRepository.findByCodeAndDeletedFalse(CODE)).willReturn(Optional.of(product));

        ProductResponse response = productService.update(CODE, updateRequest);

        assertThat(response).isEqualTo(new ProductResponse(CODE, "새 기프티콘", 2000, 1800, 50));
        assertThat(product.getName()).isEqualTo("새 기프티콘");
    }

    @Test
    void 삭제_시_상품이_없거나_이미_삭제됐으면_PRODUCT_NOT_FOUND() {
        // 이미 삭제된 상품은 findByCodeAndDeletedFalse 에서 조회되지 않는다.
        given(productRepository.findByCodeAndDeletedFalse(CODE)).willReturn(Optional.empty());

        assertErrorCode(() -> productService.delete(CODE), ProductErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void 삭제하면_row_를_지우지_않고_deleted_를_true_로_바꾼다() {
        ProductEntity product = ProductEntity.create(CODE, "기프티콘", 1500, 1000, 100);
        given(productRepository.findByCodeAndDeletedFalse(CODE)).willReturn(Optional.of(product));

        productService.delete(CODE);

        assertThat(product.isDeleted()).isTrue();
        verify(productRepository, never()).delete(any());
        verify(productRepository, never()).deleteById(any());
    }

    private void assertErrorCode(ThrowingCallable call, ProductErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
