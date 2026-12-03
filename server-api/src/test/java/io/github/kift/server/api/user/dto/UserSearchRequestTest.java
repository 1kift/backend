package io.github.kift.server.api.user.dto;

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

class UserSearchRequestTest {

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
    void 값이_없으면_기본값을_쓰고_탈퇴_여부는_전체다() {
        UserSearchRequest request = new UserSearchRequest(null, null, null, null);

        assertThat(request.name()).isNull();
        assertThat(request.withdrawn()).isNull();
        assertThat(request.page()).isZero();
        assertThat(request.size()).isEqualTo(20);
        assertThat(invalidFields(request)).isEmpty();
    }

    @Test
    void 공백뿐인_이름은_null_이다() {
        assertThat(new UserSearchRequest("   ", null, null, null).name()).isNull();
        assertThat(new UserSearchRequest("", null, null, null).name()).isNull();
    }

    @Test
    void 이름의_앞뒤_공백을_제거한다() {
        assertThat(new UserSearchRequest("  홍길동  ", null, null, null).name()).isEqualTo("홍길동");
    }

    @Test
    void 이름은_정규화_후_10자까지() {
        assertThat(invalidFields(new UserSearchRequest("가".repeat(10), null, null, null))).isEmpty();
        assertThat(invalidFields(new UserSearchRequest("  " + "가".repeat(10) + "  ", null, null, null))).isEmpty();
        assertThat(invalidFields(new UserSearchRequest("가".repeat(11), null, null, null))).containsExactly("name");
    }

    @Test
    void 페이지_크기는_1_이상_100_이하_페이지_번호는_0_이상() {
        assertThat(invalidFields(new UserSearchRequest(null, null, 0, 1))).isEmpty();
        assertThat(invalidFields(new UserSearchRequest(null, null, 0, 100))).isEmpty();
        assertThat(invalidFields(new UserSearchRequest(null, null, 0, 0))).containsExactly("size");
        assertThat(invalidFields(new UserSearchRequest(null, null, 0, 101))).containsExactly("size");
        assertThat(invalidFields(new UserSearchRequest(null, null, -1, 20))).containsExactly("page");
    }

    private static Set<String> invalidFields(UserSearchRequest request) {
        Set<ConstraintViolation<UserSearchRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
