package io.github.kift.server.api.product.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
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

    @Mock ProductRepository productRepository;
    @InjectMocks ProductService productService;

    private final ProductCreateRequest createRequest =
            new ProductCreateRequest("P-001", "기프티콘", 1500, 1000, 100);

    private final ProductUpdateRequest updateRequest =
            new ProductUpdateRequest("새 기프티콘", 2000, 1800, 50);

    @Test
    void 등록_시_상품_코드가_중복이면_DUPLICATE_PRODUCT_CODE() {
        given(productRepository.existsByCode("P-001")).willReturn(true);

        assertErrorCode(() -> productService.create(createRequest), ProductErrorCode.DUPLICATE_PRODUCT_CODE);
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void 등록_시_판매가가_정가보다_크면_INVALID_PRICE() {
        ProductCreateRequest request = new ProductCreateRequest("P-001", "기프티콘", 1000, 1500, 100);

        assertErrorCode(() -> productService.create(request), ProductErrorCode.INVALID_PRICE);
        verify(productRepository, never()).saveAndFlush(any());
    }

    @Test
    void 동시_등록으로_unique_제약에_걸리면_DUPLICATE_PRODUCT_CODE() {
        given(productRepository.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("dup"));

        assertErrorCode(() -> productService.create(createRequest), ProductErrorCode.DUPLICATE_PRODUCT_CODE);
    }

    @Test
    void 등록하면_요청_값으로_상품을_저장한다() {
        given(productRepository.saveAndFlush(any())).willAnswer(invocation -> {
            ProductEntity saved = invocation.getArgument(0);
            assertThat(saved.getCode()).isEqualTo("P-001");
            assertThat(saved.getName()).isEqualTo("기프티콘");
            assertThat(saved.getOriginalPrice()).isEqualTo(1500);
            assertThat(saved.getSellPrice()).isEqualTo(1000);
            assertThat(saved.getStock()).isEqualTo(100);
            return saved;
        });

        productService.create(createRequest);

        verify(productRepository).saveAndFlush(any());
    }

    @Test
    void 수정_시_상품이_없으면_PRODUCT_NOT_FOUND() {
        given(productRepository.findByIdAndDeletedFalse(1L)).willReturn(Optional.empty());

        assertErrorCode(() -> productService.update(1L, updateRequest), ProductErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void 수정_시_판매가가_정가보다_크면_INVALID_PRICE_이고_값은_그대로다() {
        ProductEntity product = ProductEntity.create("P-001", "기프티콘", 1500, 1000, 100);
        given(productRepository.findByIdAndDeletedFalse(1L)).willReturn(Optional.of(product));
        ProductUpdateRequest request = new ProductUpdateRequest("새 이름", 1000, 1500, 50);

        assertErrorCode(() -> productService.update(1L, request), ProductErrorCode.INVALID_PRICE);
        assertThat(product.getName()).isEqualTo("기프티콘");
        assertThat(product.getSellPrice()).isEqualTo(1000);
    }

    @Test
    void 수정하면_코드는_유지하고_나머지_값을_바꾼다() {
        ProductEntity product = ProductEntity.create("P-001", "기프티콘", 1500, 1000, 100);
        given(productRepository.findByIdAndDeletedFalse(1L)).willReturn(Optional.of(product));

        productService.update(1L, updateRequest);

        assertThat(product.getCode()).isEqualTo("P-001");
        assertThat(product.getName()).isEqualTo("새 기프티콘");
        assertThat(product.getOriginalPrice()).isEqualTo(2000);
        assertThat(product.getSellPrice()).isEqualTo(1800);
        assertThat(product.getStock()).isEqualTo(50);
    }

    @Test
    void 삭제_시_상품이_없거나_이미_삭제됐으면_PRODUCT_NOT_FOUND() {
        // 이미 삭제된 상품은 findByIdAndDeletedFalse 에서 조회되지 않는다.
        given(productRepository.findByIdAndDeletedFalse(1L)).willReturn(Optional.empty());

        assertErrorCode(() -> productService.delete(1L), ProductErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void 삭제하면_row_를_지우지_않고_deleted_를_true_로_바꾼다() {
        ProductEntity product = ProductEntity.create("P-001", "기프티콘", 1500, 1000, 100);
        given(productRepository.findByIdAndDeletedFalse(1L)).willReturn(Optional.of(product));

        productService.delete(1L);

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
