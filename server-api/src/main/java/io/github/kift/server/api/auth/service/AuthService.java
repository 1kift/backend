package io.github.kift.server.api.auth.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.dto.SignupRequest;
import io.github.kift.server.api.auth.exception.AuthErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public Long signup(SignupRequest signupRequest) {

        validateDuplicate(signupRequest);

        UserEntity user = UserEntity.create(
                signupRequest.email(),
                passwordEncoder.encode(signupRequest.password()),
                signupRequest.name(),
                signupRequest.nickname(),
                signupRequest.phone()
        );

        try {
            // 중복 검사 이후 같은 값으로 동시에 가입하면 unique 제약에서 걸린다. flush 해서 여기서 잡는다.
            return userRepository.saveAndFlush(user).getId();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_USER);
        }
    }

    @Transactional(readOnly = true)
    public boolean isEmailAvailable(String email) {
        return !userRepository.existsByEmail(email);
    }

    @Transactional(readOnly = true)
    public boolean isNicknameAvailable(String nickname) {
        return !userRepository.existsByNickname(nickname);
    }

    @Transactional(readOnly = true)
    public boolean isPhoneAvailable(String phone) {
        return !userRepository.existsByPhone(phone);
    }

    private void validateDuplicate(SignupRequest request) {
        if (userRepository.existsByEmail(request.email())) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_EMAIL);
        }
        if (userRepository.existsByNickname(request.nickname())) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_NICKNAME);
        }
        if (userRepository.existsByPhone(request.phone())) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_PHONE);
        }
    }
}
