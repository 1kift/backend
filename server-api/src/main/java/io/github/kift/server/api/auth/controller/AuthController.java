package io.github.kift.server.api.auth.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.dto.AvailabilityResponse;
import io.github.kift.server.api.auth.dto.RefreshTokenRequest;
import io.github.kift.server.api.auth.dto.ReissueResponse;
import io.github.kift.server.api.auth.dto.SignupRequest;
import io.github.kift.server.api.auth.service.AuthService;
import io.github.kift.server.api.auth.service.AuthTokenService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import static io.github.kift.server.api.auth.dto.UserFieldRules.*;

/**
 * 로그인(POST /api/v1/auth/login)은 컨트롤러가 아니라 JWTAuthenticationFilter 가 처리한다.
 *
 * 중복 검사 파라미터 검증은 Spring MVC 내장 메서드 검증으로 동작한다 (클래스에 @Validated 를 붙이지 않는다).
 * 실패하면 HandlerMethodValidationException -> GlobalExceptionHandler 에서 400.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final AuthTokenService authTokenService;

    @PostMapping("/reissue")
    public ApiResponse<ReissueResponse> reissue(@RequestBody @Valid RefreshTokenRequest request) {
        return ApiResponse.ok(authTokenService.reissue(request.refreshToken()));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestBody @Valid RefreshTokenRequest request) {
        authTokenService.logout(request.refreshToken());
        return ApiResponse.ok();
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Long> signup(@RequestBody @Valid SignupRequest signupRequest) {
        return ApiResponse.ok(authService.signup(signupRequest), "회원가입이 완료되었습니다.");
    }

    @GetMapping("/check/email")
    public ApiResponse<AvailabilityResponse> checkEmail(
            @RequestParam("value")
            @NotBlank(message = EMAIL_REQUIRED)
            @Email(message = EMAIL_MESSAGE)
            @Size(max = EMAIL_MAX, message = EMAIL_MESSAGE)
            String email) {
        return ApiResponse.ok(new AvailabilityResponse(authService.isEmailAvailable(email)));
    }

    @GetMapping("/check/nickname")
    public ApiResponse<AvailabilityResponse> checkNickname(
            @RequestParam("value")
            @NotBlank(message = NICKNAME_REQUIRED)
            @Size(max = NICKNAME_MAX, message = NICKNAME_MESSAGE)
            String nickname) {
        return ApiResponse.ok(new AvailabilityResponse(authService.isNicknameAvailable(nickname)));
    }

    @GetMapping("/check/phone")
    public ApiResponse<AvailabilityResponse> checkPhone(
            @RequestParam("value")
            @NotBlank(message = PHONE_REQUIRED)
            @Pattern(regexp = PHONE_REGEX, message = PHONE_MESSAGE)
            String phone) {
        return ApiResponse.ok(new AvailabilityResponse(authService.isPhoneAvailable(phone)));
    }
}
