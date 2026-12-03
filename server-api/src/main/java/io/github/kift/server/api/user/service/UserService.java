package io.github.kift.server.api.user.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.exception.AuthErrorCode;
import io.github.kift.server.api.user.dto.MyInfoResponse;
import io.github.kift.server.api.user.dto.UserSearchRequest;
import io.github.kift.server.api.user.dto.UserSummaryResponse;
import io.github.kift.server.api.user.dto.UserUpdateRequest;
import io.github.kift.server.api.user.dto.UserWithdrawRequest;
import io.github.kift.server.api.user.exception.UserErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {

    // 이름순. 동명이인은 가입순(id)으로 정렬해서 페이지가 바뀌어도 순서가 흔들리지 않게 한다.
    private static final Sort NAME_ORDER = Sort.by(Sort.Order.asc("name"), Sort.Order.asc("id"));

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public MyInfoResponse getMyInfo(Long userId) {
        return MyInfoResponse.from(findActiveUser(userId));
    }

    /**
     * 수정/탈퇴 화면에 들어가기 전에 본인 확인용으로 쓴다.
     * 결과가 서버에 남지 않으므로(JWT, 세션 없음) 수정/탈퇴 요청에서도 비밀번호를 다시 확인한다.
     */
    public void verifyPassword(Long userId, String password) {
        checkPassword(findActiveUser(userId), password);
    }

    @Transactional
    public MyInfoResponse updateMyInfo(Long userId, UserUpdateRequest request) {
        UserEntity user = findActiveUser(userId);
        checkPassword(user, request.currentPassword());

        // 바뀐 값만 검사한다. 바뀐 새 값은 내 row 에 없으므로 전체 대상으로 검사해도 본인과 겹치지 않는다.
        if (!user.getNickname().equals(request.nickname()) && userRepository.existsByNickname(request.nickname())) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_NICKNAME);
        }
        if (!user.getPhone().equals(request.phone()) && userRepository.existsByPhone(request.phone())) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_PHONE);
        }

        user.updateProfile(request.name(), request.nickname(), request.phone());

        try {
            // 중복 검사 이후 같은 값으로 동시에 수정/가입하면 unique 제약에서 걸린다. flush 해서 여기서 잡는다.
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_USER);
        }

        return MyInfoResponse.from(user);
    }

    /**
     * soft delete. row 와 email/nickname/phone 은 남고, 이후 로그인과 기존 토큰은 막힌다 (CustomUserDetailsService).
     */
    @Transactional
    public void withdraw(Long userId, UserWithdrawRequest request) {
        UserEntity user = findActiveUser(userId);
        checkPassword(user, request.currentPassword());

        user.withdraw();
    }

    // 관리자 회원 목록. 탈퇴 회원도 조회 대상이다 (withdrawn 조건으로 거른다).
    public PageResponse<UserSummaryResponse> search(UserSearchRequest request) {
        Page<UserEntity> result = userRepository.search(
                request.name(),
                request.withdrawn(),
                PageRequest.of(request.page(), request.size(), NAME_ORDER));

        return PageResponse.of(
                result.map(UserSummaryResponse::from).getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements()
        );
    }

    // 탈퇴 회원은 없는 회원으로 취급한다.
    private UserEntity findActiveUser(Long userId) {
        return userRepository.findByIdAndDeletedFalse(userId)
                .orElseThrow(() -> new BusinessException(UserErrorCode.USER_NOT_FOUND));
    }

    private void checkPassword(UserEntity user, String rawPassword) {
        if (!passwordEncoder.matches(rawPassword, user.getPassword())) {
            throw new BusinessException(UserErrorCode.INVALID_PASSWORD);
        }
    }
}
