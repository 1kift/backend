package io.github.kift.server.api.event.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class EventCreateRequestValidationTest {

    private static final LocalDateTime OPEN_AT = LocalDateTime.of(2026, 12, 10, 10, 0);
    private static final LocalDateTime CLOSE_AT = LocalDateTime.of(2026, 12, 10, 12, 0);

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
        assertThat(invalidFields(new EventCreateRequest("A001", 3000, 3, OPEN_AT, CLOSE_AT))).isEmpty();
    }

    @Test
    void 모든_필드는_필수다() {
        assertThat(invalidFields(new EventCreateRequest(null, null, null, null, null)))
                .containsExactlyInAnyOrder("productCode", "price", "stock", "openAt", "closeAt");
    }

    @Test
    void 가격은_0_이상이면_된다() {
        assertThat(invalidFields(new EventCreateRequest("A001", 0, 3, OPEN_AT, CLOSE_AT))).isEmpty();
        assertThat(invalidFields(new EventCreateRequest("A001", -1, 3, OPEN_AT, CLOSE_AT))).containsExactly("price");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void 재고는_1_이상이어야_한다(int stock) {
        assertThat(invalidFields(new EventCreateRequest("A001", 3000, stock, OPEN_AT, CLOSE_AT)))
                .containsExactly("stock");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a001", "A_001", "A/001"})
    void 상품_코드_형식이_틀리면_거부한다(String productCode) {
        assertThat(invalidFields(new EventCreateRequest(productCode, 3000, 3, OPEN_AT, CLOSE_AT)))
                .containsExactly("productCode");
    }

    private static Set<String> invalidFields(EventCreateRequest request) {
        Set<ConstraintViolation<EventCreateRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
