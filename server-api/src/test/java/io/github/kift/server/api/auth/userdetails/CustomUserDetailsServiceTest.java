package io.github.kift.server.api.auth.userdetails;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

/**
 * 로그인과 토큰 검증이 모두 이 서비스로 회원을 읽는다.
 * 탈퇴 회원을 못 찾게 하면 로그인은 LOGIN_FAILED, 이미 발급된 토큰은 INVALID_TOKEN 이 된다 (SecurityConfigTest 참고).
 */
@ExtendWith(MockitoExtension.class)
class CustomUserDetailsServiceTest {

    @Mock UserRepository userRepository;
    @InjectMocks CustomUserDetailsService customUserDetailsService;

    @Test
    void 활성_회원은_조회된다() {
        UserEntity user = UserEntity.create("user@kift.io", "hashed", "홍길동", "길동", "01012345678");
        given(userRepository.findByEmailAndDeletedFalse("user@kift.io")).willReturn(Optional.of(user));

        UserDetails details = customUserDetailsService.loadUserByUsername("user@kift.io");

        assertThat(details.getUsername()).isEqualTo("user@kift.io");
    }

    @Test
    void 탈퇴_회원은_없는_회원으로_취급한다() {
        given(userRepository.findByEmailAndDeletedFalse("deleted@kift.io")).willReturn(Optional.empty());

        assertThatThrownBy(() -> customUserDetailsService.loadUserByUsername("deleted@kift.io"))
                .isInstanceOf(UsernameNotFoundException.class);
    }
}
