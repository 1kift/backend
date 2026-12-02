package io.github.kift.server.api.product.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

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

    private void assertErrorCode(ThrowingCallable call, ProductErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
