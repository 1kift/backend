package io.github.kift.server.api.user.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.user.dto.MyInfoResponse;
import io.github.kift.server.api.user.dto.PasswordVerifyRequest;
import io.github.kift.server.api.user.dto.UserSearchRequest;
import io.github.kift.server.api.user.dto.UserSummaryResponse;
import io.github.kift.server.api.user.dto.UserUpdateRequest;
import io.github.kift.server.api.user.dto.UserWithdrawRequest;
import io.github.kift.server.api.user.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * GET /api/v1/users(회원 목록)는 관리자 전용, /me 경로는 로그인한 본인의 정보만 다룬다 (SecurityConfig 참고).
 * principal 의 UserEntity 는 인증 필터에서 읽은 준영속 엔티티라서 id 만 꺼내 넘기고, 서비스에서 다시 조회한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    // 관리자 전용 (SecurityConfig). 검색 조건 검증 실패는 MethodArgumentNotValidException -> 400.
    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<PageResponse<UserSummaryResponse>> search(@ModelAttribute @Valid UserSearchRequest request) {
        return ApiResponse.ok(userService.search(request), "회원 목록이 조회되었습니다.");
    }

    @GetMapping("/me")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<MyInfoResponse> getMyInfo(@AuthenticationPrincipal CustomUserDetails principal) {
        return ApiResponse.ok(userService.getMyInfo(principal.getUser().getId()), "회원 정보가 조회되었습니다.");
    }

    @PutMapping("/me")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<MyInfoResponse> updateMyInfo(@AuthenticationPrincipal CustomUserDetails principal,
                                                    @RequestBody @Valid UserUpdateRequest request) {
        return ApiResponse.ok(userService.updateMyInfo(principal.getUser().getId(), request), "회원 정보가 수정되었습니다.");
    }

    // 비밀번호를 body 로 받는다. 탈퇴 후에는 같은 토큰으로 요청하면 401 INVALID_TOKEN 이 된다.
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<Void> withdraw(@AuthenticationPrincipal CustomUserDetails principal,
                                      @RequestBody @Valid UserWithdrawRequest request) {
        userService.withdraw(principal.getUser().getId(), request);
        return ApiResponse.ok(null, "회원 탈퇴가 완료되었습니다.");
    }

    // 일치하면 200, 불일치하면 400 INVALID_PASSWORD.
    @PostMapping("/me/password/verify")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<Void> verifyPassword(@AuthenticationPrincipal CustomUserDetails principal,
                                            @RequestBody @Valid PasswordVerifyRequest request) {
        userService.verifyPassword(principal.getUser().getId(), request.password());
        return ApiResponse.ok(null, "비밀번호가 확인되었습니다.");
    }
}
