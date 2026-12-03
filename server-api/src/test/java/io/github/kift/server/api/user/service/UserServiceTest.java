package io.github.kift.server.api.user.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.ErrorCode;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.user.dto.MyInfoResponse;
import io.github.kift.server.api.user.exception.UserErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    static final Long USER_ID = 1L;

    @Mock UserRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;
    @InjectMocks UserService userService;

    private final UserEntity user = UserEntity.create("user@kift.io", "hashed", "홍길동", "길동", "01012345678");

    // ---------- 내 정보 조회 ----------

    @Test
    void 내_정보를_조회한다() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.of(user));

        MyInfoResponse response = userService.getMyInfo(USER_ID);

        assertThat(response.email()).isEqualTo("user@kift.io");
        assertThat(response.nickname()).isEqualTo("길동");
        assertThat(response.phone()).isEqualTo("01012345678");
    }

    @Test
    void 없거나_탈퇴한_회원이면_USER_NOT_FOUND() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.empty());

        assertError(() -> userService.getMyInfo(USER_ID), UserErrorCode.USER_NOT_FOUND);
    }

    // ---------- 비밀번호 확인 ----------

    @Test
    void 비밀번호가_일치하면_예외가_없다() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.of(user));
        given(passwordEncoder.matches("password1!", "hashed")).willReturn(true);

        assertThatCode(() -> userService.verifyPassword(USER_ID, "password1!")).doesNotThrowAnyException();
    }

    @Test
    void 비밀번호가_틀리면_INVALID_PASSWORD() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.of(user));
        given(passwordEncoder.matches("wrong", "hashed")).willReturn(false);

        assertError(() -> userService.verifyPassword(USER_ID, "wrong"), UserErrorCode.INVALID_PASSWORD);
    }

    @Test
    void 탈퇴한_회원은_비밀번호_확인을_할_수_없다() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.empty());

        assertError(() -> userService.verifyPassword(USER_ID, "password1!"), UserErrorCode.USER_NOT_FOUND);
    }

    // ---------- helpers ----------

    private static void assertError(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
