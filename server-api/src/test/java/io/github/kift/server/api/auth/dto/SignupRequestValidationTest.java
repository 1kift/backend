package io.github.kift.server.api.auth.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class SignupRequestValidationTest {

    static jakarta.validation.ValidatorFactory factory;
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
        assertThat(invalidFields(valid())).isEmpty();
    }

    @Test
    void 모든_필드는_필수다() {
        assertThat(invalidFields(new SignupRequest(null, null, null, null, null)))
                .containsExactlyInAnyOrder("email", "password", "name", "nickname", "phone");
        assertThat(invalidFields(new SignupRequest(" ", " ", " ", " ", " ")))
                .containsExactlyInAnyOrder("email", "password", "name", "nickname", "phone");
    }

    @ParameterizedTest
    @ValueSource(strings = {"password", "12345678", "Abc!1234Abc!1234Abc!", "!@#$%^&*", "a-b_c.d~e"})
    void 비밀번호_허용(String password) {
        assertThat(invalidFields(withPassword(password))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "1234567",                  // 7자
            "Abc!1234Abc!1234Abc!1",    // 21자
            "pass word1",               // 공백
            "비밀번호12345678",          // 한글
            "pässwörd12"                // ASCII 외 문자
    })
    void 비밀번호_거부(String password) {
        assertThat(invalidFields(withPassword(password))).containsExactly("password");
    }

    @Test
    void 이메일_형식() {
        assertThat(invalidFields(new SignupRequest("not-email", "password1!", "홍길동", "길동", "01012345678")))
                .containsExactly("email");
        String tooLong = "a".repeat(250) + "@kift.io"; // 258자
        assertThat(invalidFields(new SignupRequest(tooLong, "password1!", "홍길동", "길동", "01012345678")))
                .contains("email");
    }

    @Test
    void 이름은_10자_닉네임은_20자까지() {
        assertThat(invalidFields(new SignupRequest("user@kift.io", "password1!", "가".repeat(10), "n".repeat(20), "01012345678")))
                .isEmpty();
        assertThat(invalidFields(new SignupRequest("user@kift.io", "password1!", "가".repeat(11), "n".repeat(21), "01012345678")))
                .containsExactlyInAnyOrder("name", "nickname");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0101234567", "010123456789", "010-1234-5678", "01112345678", "0101234567a"})
    void 전화번호_거부(String phone) {
        assertThat(invalidFields(new SignupRequest("user@kift.io", "password1!", "홍길동", "길동", phone)))
                .containsExactly("phone");
    }

    private static SignupRequest valid() {
        return new SignupRequest("user@kift.io", "password1!", "홍길동", "길동", "01012345678");
    }

    private static SignupRequest withPassword(String password) {
        return new SignupRequest("user@kift.io", password, "홍길동", "길동", "01012345678");
    }

    private static Set<String> invalidFields(SignupRequest request) {
        Set<ConstraintViolation<SignupRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
