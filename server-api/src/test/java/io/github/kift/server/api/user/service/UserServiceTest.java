package io.github.kift.server.api.user.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.ErrorCode;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.exception.AuthErrorCode;
import io.github.kift.server.api.user.dto.MyInfoResponse;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.server.api.user.dto.UserSearchRequest;
import io.github.kift.server.api.user.dto.UserSummaryResponse;
import io.github.kift.server.api.user.dto.UserUpdateRequest;
import io.github.kift.server.api.user.dto.UserWithdrawRequest;
import io.github.kift.server.api.user.exception.UserErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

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

    // ---------- 내 정보 수정 ----------

    @Test
    void 내_정보를_수정한다() {
        givenActiveUserWithPassword();
        given(userRepository.existsByNickname("새닉네임")).willReturn(false);
        given(userRepository.existsByPhone("01099998888")).willReturn(false);

        MyInfoResponse response = userService.updateMyInfo(USER_ID, update("김철수", "새닉네임", "01099998888"));

        assertThat(user.getName()).isEqualTo("김철수");
        assertThat(response.nickname()).isEqualTo("새닉네임");
        assertThat(response.phone()).isEqualTo("01099998888");
        assertThat(response.email()).isEqualTo("user@kift.io");
        verify(userRepository).flush();
    }

    @Test
    void 닉네임과_휴대전화가_그대로면_중복_검사를_하지_않는다() {
        givenActiveUserWithPassword();

        userService.updateMyInfo(USER_ID, update("김철수", "길동", "01012345678"));

        verify(userRepository, never()).existsByNickname(anyString());
        verify(userRepository, never()).existsByPhone(anyString());
        assertThat(user.getName()).isEqualTo("김철수");
    }

    @Test
    void 수정할_때_비밀번호가_틀리면_INVALID_PASSWORD() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.of(user));
        given(passwordEncoder.matches("wrong", "hashed")).willReturn(false);

        assertError(() -> userService.updateMyInfo(USER_ID,
                        new UserUpdateRequest("wrong", "김철수", "길동", "01012345678")),
                UserErrorCode.INVALID_PASSWORD);
        assertThat(user.getName()).isEqualTo("홍길동");
    }

    @Test
    void 바꾼_닉네임이_중복이면_DUPLICATE_NICKNAME() {
        givenActiveUserWithPassword();
        given(userRepository.existsByNickname("관리")).willReturn(true);

        assertError(() -> userService.updateMyInfo(USER_ID, update("홍길동", "관리", "01012345678")),
                AuthErrorCode.DUPLICATE_NICKNAME);
        assertThat(user.getNickname()).isEqualTo("길동");
    }

    @Test
    void 바꾼_휴대전화가_중복이면_DUPLICATE_PHONE() {
        givenActiveUserWithPassword();
        given(userRepository.existsByPhone("01087654321")).willReturn(true);

        assertError(() -> userService.updateMyInfo(USER_ID, update("홍길동", "길동", "01087654321")),
                AuthErrorCode.DUPLICATE_PHONE);
        assertThat(user.getPhone()).isEqualTo("01012345678");
    }

    @Test
    void 동시_수정으로_unique_제약에_걸리면_DUPLICATE_USER() {
        givenActiveUserWithPassword();
        given(userRepository.existsByNickname("새닉네임")).willReturn(false);
        willThrow(new DataIntegrityViolationException("dup")).given(userRepository).flush();

        assertError(() -> userService.updateMyInfo(USER_ID, update("홍길동", "새닉네임", "01012345678")),
                AuthErrorCode.DUPLICATE_USER);
    }

    // ---------- 회원 탈퇴 ----------

    @Test
    void 탈퇴하면_row_를_지우지_않고_deleted_와_deletedAt_을_채운다() {
        givenActiveUserWithPassword();

        userService.withdraw(USER_ID, new UserWithdrawRequest("password1!"));

        assertThat(user.isDeleted()).isTrue();
        assertThat(user.getDeletedAt()).isNotNull();
        assertThat(user.getEmail()).isEqualTo("user@kift.io");
        verify(userRepository, never()).delete(any());
    }

    @Test
    void 탈퇴할_때_비밀번호가_틀리면_INVALID_PASSWORD() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.of(user));
        given(passwordEncoder.matches("wrong", "hashed")).willReturn(false);

        assertError(() -> userService.withdraw(USER_ID, new UserWithdrawRequest("wrong")),
                UserErrorCode.INVALID_PASSWORD);
        assertThat(user.isDeleted()).isFalse();
    }

    @Test
    void 이미_탈퇴한_회원이면_USER_NOT_FOUND() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.empty());

        assertError(() -> userService.withdraw(USER_ID, new UserWithdrawRequest("password1!")),
                UserErrorCode.USER_NOT_FOUND);
    }

    // ---------- 관리자 회원 목록 ----------

    @Test
    void 목록_조회_시_기본_조건이면_전체를_이름순으로_조회한다() {
        given(userRepository.search(any(), any(), any())).willReturn(Page.empty());

        userService.search(new UserSearchRequest(null, null, null, null));

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository).search(isNull(), isNull(), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isZero();
        assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
        assertThat(pageable.getValue().getSort())
                .isEqualTo(Sort.by(Sort.Order.asc("name"), Sort.Order.asc("id")));
    }

    @Test
    void 목록_조회_시_검색_조건을_그대로_넘긴다() {
        given(userRepository.search(any(), any(), any())).willReturn(Page.empty());

        userService.search(new UserSearchRequest("  홍길동  ", true, 2, 50));

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository).search(eq("홍길동"), eq(true), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(50);
    }

    @Test
    void 목록_조회_결과를_페이지_응답으로_변환한다() {
        user.withdraw();
        given(userRepository.search(any(), any(), any()))
                .willReturn(new PageImpl<>(List.of(user), PageRequest.of(0, 1), 3));

        PageResponse<UserSummaryResponse> response = userService.search(new UserSearchRequest(null, true, 0, 1));

        assertThat(response.content()).singleElement().satisfies(summary -> {
            assertThat(summary.email()).isEqualTo("user@kift.io");
            assertThat(summary.deleted()).isTrue();
            assertThat(summary.deletedAt()).isNotNull();
        });
        assertThat(response.totalElements()).isEqualTo(3);
        assertThat(response.totalPages()).isEqualTo(3);
    }

    // ---------- helpers ----------

    private void givenActiveUserWithPassword() {
        given(userRepository.findByIdAndDeletedFalse(USER_ID)).willReturn(Optional.of(user));
        given(passwordEncoder.matches("password1!", "hashed")).willReturn(true);
    }

    private static UserUpdateRequest update(String name, String nickname, String phone) {
        return new UserUpdateRequest("password1!", name, nickname, phone);
    }

    private static void assertError(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
