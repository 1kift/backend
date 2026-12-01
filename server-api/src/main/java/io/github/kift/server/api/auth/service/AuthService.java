package io.github.kift.server.api.auth.service;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.dto.SignupRequest;
import lombok.RequiredArgsConstructor;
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

        UserEntity user = UserEntity.create(
                signupRequest.email(),
                passwordEncoder.encode(signupRequest.password()),
                signupRequest.name(),
                signupRequest.nickname(),
                signupRequest.phone()
        );

        return userRepository.save(user).getId();
    }
}
