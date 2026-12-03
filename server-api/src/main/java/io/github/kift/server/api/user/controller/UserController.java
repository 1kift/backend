package io.github.kift.server.api.user.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.user.dto.MyInfoResponse;
import io.github.kift.server.api.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * /me 경로는 로그인한 본인의 정보만 다룬다.
 * principal 의 UserEntity 는 인증 필터에서 읽은 준영속 엔티티라서 id 만 꺼내 넘기고, 서비스에서 다시 조회한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    @GetMapping("/me")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<MyInfoResponse> getMyInfo(@AuthenticationPrincipal CustomUserDetails principal) {
        return ApiResponse.ok(userService.getMyInfo(principal.getUser().getId()), "회원 정보가 조회되었습니다.");
    }
}
