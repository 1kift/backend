package io.github.kift.server.api.auth.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.dto.SignupRequest;
import io.github.kift.server.api.auth.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Long> signup(@RequestBody @Valid SignupRequest signupRequest) {
        return ApiResponse.ok(authService.signup(signupRequest), "회원가입이 완료되었습니다.");
    }
}
