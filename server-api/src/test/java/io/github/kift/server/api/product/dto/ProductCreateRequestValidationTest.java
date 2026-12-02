package io.github.kift.server.api.product.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ProductCreateRequestValidationTest {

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
    void 올바른_요청은_통과한다() {
        assertThat(invalidFields(withCode("P-001"))).isEmpty();
    }

    @Test
    void 모든_필드는_필수다() {
        assertThat(invalidFields(new ProductCreateRequest(null, null, null, null, null)))
                .containsExactlyInAnyOrder("code", "name", "originalPrice", "sellPrice", "stock");
    }

    @ParameterizedTest
    @ValueSource(strings = {"P-001", "GIFT1000", "A", "ABCDEFGHIJ0123456789"})
    void 상품_코드_허용(String code) {
        assertThat(invalidFields(withCode(code))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "p-001",                    // 소문자
            "P_001",                    // 언더스코어
            "P/001",                    // 경로 구분자
            "P 001",                    // 공백
            "P%20",                     // 퍼센트
            "상품001",                   // 한글
            "ABCDEFGHIJ01234567890"     // 21자
    })
    void 상품_코드_거부(String code) {
        assertThat(invalidFields(withCode(code))).containsExactly("code");
    }

    @Test
    void 가격과_재고는_음수일_수_없다() {
        assertThat(invalidFields(new ProductCreateRequest("P-001", "기프티콘", -1, -1, -1)))
                .containsExactlyInAnyOrder("originalPrice", "sellPrice", "stock");
    }

    private static ProductCreateRequest withCode(String code) {
        return new ProductCreateRequest(code, "기프티콘", 1500, 1000, 100);
    }

    private static Set<String> invalidFields(ProductCreateRequest request) {
        Set<ConstraintViolation<ProductCreateRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
