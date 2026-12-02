package io.github.kift.server.api.auth.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.dto.SignupRequest;
import io.github.kift.server.api.auth.exception.AuthErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock UserRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;
    @InjectMocks AuthService authService;

    private final SignupRequest request =
            new SignupRequest("user@kift.io", "password1!", "홍길동", "길동", "01012345678");

    @Test
    void 이메일이_중복이면_DUPLICATE_EMAIL() {
        given(userRepository.existsByEmail("user@kift.io")).willReturn(true);

        assertDuplicate(AuthErrorCode.DUPLICATE_EMAIL);
    }

    @Test
    void 닉네임이_중복이면_DUPLICATE_NICKNAME() {
        given(userRepository.existsByNickname("길동")).willReturn(true);

        assertDuplicate(AuthErrorCode.DUPLICATE_NICKNAME);
    }

    @Test
    void 전화번호가_중복이면_DUPLICATE_PHONE() {
        given(userRepository.existsByPhone("01012345678")).willReturn(true);

        assertDuplicate(AuthErrorCode.DUPLICATE_PHONE);
    }

    @Test
    void 동시_가입으로_unique_제약에_걸리면_DUPLICATE_USER() {
        given(passwordEncoder.encode("password1!")).willReturn("hashed");
        given(userRepository.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("dup"));

        assertThatThrownBy(() -> authService.signup(request))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(AuthErrorCode.DUPLICATE_USER);
    }

    @Test
    void 가입하면_비밀번호를_암호화해서_저장한다() {
        given(passwordEncoder.encode("password1!")).willReturn("hashed");
        given(userRepository.saveAndFlush(any())).willAnswer(invocation -> {
            UserEntity saved = invocation.getArgument(0);
            assertThat(saved.getPassword()).isEqualTo("hashed");
            return saved;
        });

        authService.signup(request);

        verify(userRepository).saveAndFlush(any());
    }

    @Test
    void 중복_검사_결과를_그대로_돌려준다() {
        given(userRepository.existsByEmail("used@kift.io")).willReturn(true);

        assertThat(authService.isEmailAvailable("used@kift.io")).isFalse();
        assertThat(authService.isEmailAvailable("new@kift.io")).isTrue();
    }

    private void assertDuplicate(AuthErrorCode expected) {
        assertThatThrownBy(() -> authService.signup(request))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
        verify(userRepository, never()).saveAndFlush(any());
    }
}
