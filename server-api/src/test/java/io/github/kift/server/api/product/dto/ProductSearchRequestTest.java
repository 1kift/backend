package io.github.kift.server.api.product.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ProductSearchRequestTest {

    static ValidatorFactory factory;
    static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void 값이_없으면_기본값을_쓴다() {
        ProductSearchRequest request = new ProductSearchRequest(null, null, null, null);

        assertThat(request.keyword()).isNull();
        assertThat(request.includeDeleted()).isFalse();
        assertThat(request.page()).isZero();
        assertThat(request.size()).isEqualTo(20);
        assertThat(invalidFields(request)).isEmpty();
    }

    @Test
    void 공백뿐인_검색어는_null_이다() {
        assertThat(new ProductSearchRequest("   ", null, null, null).keyword()).isNull();
        assertThat(new ProductSearchRequest("", null, null, null).keyword()).isNull();
    }

    @Test
    void 검색어의_앞뒤_공백을_제거한다() {
        assertThat(new ProductSearchRequest("  기프티  ", null, null, null).keyword()).isEqualTo("기프티");
    }

    @Test
    void 페이지_크기는_1_이상_100_이하() {
        assertThat(invalidFields(new ProductSearchRequest(null, null, 0, 1))).isEmpty();
        assertThat(invalidFields(new ProductSearchRequest(null, null, 0, 100))).isEmpty();
        assertThat(invalidFields(new ProductSearchRequest(null, null, 0, 0))).containsExactly("size");
        assertThat(invalidFields(new ProductSearchRequest(null, null, 0, 101))).containsExactly("size");
    }

    @Test
    void 페이지_번호는_0_이상() {
        assertThat(invalidFields(new ProductSearchRequest(null, null, -1, 20))).containsExactly("page");
    }

    @Test
    void 검색어는_정규화_후_20자까지() {
        assertThat(invalidFields(new ProductSearchRequest("가".repeat(20), null, null, null))).isEmpty();
        // 앞뒤 공백은 제거된 뒤 검증되므로 길이에 포함되지 않는다.
        assertThat(invalidFields(new ProductSearchRequest("  " + "가".repeat(20) + "  ", null, null, null))).isEmpty();
        assertThat(invalidFields(new ProductSearchRequest("가".repeat(21), null, null, null))).containsExactly("keyword");
    }

    private static Set<String> invalidFields(ProductSearchRequest request) {
        Set<ConstraintViolation<ProductSearchRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
