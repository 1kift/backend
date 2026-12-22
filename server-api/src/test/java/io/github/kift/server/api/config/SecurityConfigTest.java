package io.github.kift.server.api.config;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.common.jwt.config.JwtConfig;
import io.github.kift.common.web.config.WebConfig;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.controller.AuthController;
import io.github.kift.server.api.auth.service.AuthService;
import io.github.kift.server.api.auth.service.AuthTokenService;
import io.github.kift.server.api.auth.service.RefreshTokenStore;
import io.github.kift.server.api.auth.userdetails.CustomUserDetailsService;
import io.github.kift.server.api.event.controller.EventController;
import io.github.kift.server.api.event.service.EventService;
import io.github.kift.server.api.user.controller.UserController;
import io.github.kift.server.api.user.service.UserService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 실제 SecurityConfig 필터 체인을 MockMvc 로 통과시켜 인증/인가 동작을 검증한다.
 * DB 없이 돌리기 위해 ApiApplication(JpaConfig import) 대신 필요한 설정만 올린다.
 */
@WebMvcTest
@ContextConfiguration(classes = {
        SecurityConfig.class, JwtConfig.class, WebConfig.class, CustomUserDetailsService.class,
        AuthController.class, AuthTokenService.class, UserController.class, EventController.class
})
// 로그인 응답의 유효기간은 server-api의 application.yaml 설정으로 검증한다.
@TestPropertySource(properties = "kift.jwt.secret-key=" + SecurityConfigTest.SECRET)
class SecurityConfigTest {

    static final String SECRET = "a2lmdC10ZXN0LXNlY3JldC1rZXktMDEyMzQ1Njc4OWFiY2RlZg==";
    static final String EMAIL = "user@kift.io";
    static final String ADMIN_EMAIL = "admin@kift.io";
    static final String PASSWORD = "password1!";
    static final String PROTECTED_URL = "/api/v1/users/me";
    static final String EVENT_ID = "6f1c2b9a-0000-4000-8000-000000000001";

    @Autowired MockMvc mockMvc;
    @Autowired JWTUtil jwtUtil;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired ObjectMapper objectMapper;

    @MockitoBean UserRepository userRepository;
    @MockitoBean RefreshTokenStore refreshTokenStore;
    @MockitoBean AuthService authService;
    @MockitoBean UserService userService;
    @MockitoBean EventService eventService;

    @BeforeEach
    void setUp() {
        UserEntity user = UserEntity.create(EMAIL, passwordEncoder.encode(PASSWORD), "홍길동", "길동", "01012345678");
        UserEntity admin = UserEntity.createAdmin(ADMIN_EMAIL, passwordEncoder.encode(PASSWORD), "관리자", "관리", "01087654321");
        ReflectionTestUtils.setField(user, "id", 1L);
        ReflectionTestUtils.setField(admin, "id", 2L);
        given(userRepository.findByEmailAndDeletedFalse(EMAIL)).willReturn(Optional.of(user));
        given(userRepository.findByEmailAndDeletedFalse(ADMIN_EMAIL)).willReturn(Optional.of(admin));
    }

    // ---------- 보호 API ----------

    @Test
    void 토큰_없이_보호_API_를_호출하면_401() throws Exception {
        mockMvc.perform(get(PROTECTED_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void 유효한_access_토큰이면_보호_API_를_호출할_수_있다() throws Exception {
        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void refresh_토큰으로는_보호_API_를_호출할_수_없다() throws Exception {
        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(jwtUtil.createRefreshToken(EMAIL))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_TOKEN"));
    }

    @Test
    void 만료된_토큰이면_401_TOKEN_EXPIRED() throws Exception {
        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(expiredToken())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));
    }

    @Test
    void 토큰의_사용자가_없으면_401_INVALID_TOKEN() throws Exception {
        String token = jwtUtil.createAccessToken("deleted@kift.io", "탈퇴", "탈퇴", "USER");

        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_TOKEN"));
    }

    @Test
    void api_밖의_경로도_인증이_필요하다() throws Exception {
        mockMvc.perform(get("/internal/anything"))
                .andExpect(status().isUnauthorized());
    }

    // ---------- 공개 API ----------

    @Test
    void 만료된_토큰이_헤더에_있어도_공개_API_는_호출된다() throws Exception {
        given(authService.isEmailAvailable("new@kift.io")).willReturn(true);

        mockMvc.perform(get("/api/v1/auth/check/email").param("value", "new@kift.io")
                        .header(HttpHeaders.AUTHORIZATION, bearer(expiredToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(true));
    }

    @Test
    void 중복_검사_파라미터_형식이_틀리면_400() throws Exception {
        mockMvc.perform(get("/api/v1/auth/check/phone").param("value", "010-1234-5678"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.errors[0].field").value("phone"));
    }

    @Test
    void 중복_검사_파라미터가_없으면_400() throws Exception {
        mockMvc.perform(get("/api/v1/auth/check/nickname"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void 회원가입_입력값이_잘못되면_400_과_필드_에러() throws Exception {
        String body = """
                {"email":"not-email","password":"short","name":"","nickname":"n","phone":"0101234"}
                """;

        mockMvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.errors.length()").value(4));
    }

    // ---------- 회원 ----------

    @Test
    void 비밀번호_확인은_비로그인이면_401() throws Exception {
        mockMvc.perform(post("/api/v1/users/me/password/verify").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"password":"password1!"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 비밀번호_확인에_비밀번호가_비어_있으면_400() throws Exception {
        mockMvc.perform(post("/api/v1/users/me/password/verify").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken()))
                        .content("""
                                {"password":" "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.errors[0].field").value("password"));
    }

    @Test
    void 비밀번호_확인에_성공하면_200() throws Exception {
        mockMvc.perform(post("/api/v1/users/me/password/verify").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken()))
                        .content("""
                                {"password":"password1!"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void 내_정보_수정_입력값이_잘못되면_400_과_필드_에러() throws Exception {
        // currentPassword 누락, name 공백, phone 형식 오류
        String body = """
                {"name":"","nickname":"길동","phone":"010-1234-5678"}
                """;

        mockMvc.perform(put("/api/v1/users/me").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken()))
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.errors.length()").value(3));
    }

    @Test
    void 회원_탈퇴는_비로그인이면_401_비밀번호가_없으면_400() throws Exception {
        mockMvc.perform(delete("/api/v1/users/me").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"password1!"}
                                """))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(delete("/api/v1/users/me").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken()))
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.errors[0].field").value("currentPassword"));
    }

    @Test
    void 회원_목록은_비로그인이면_401_일반_사용자면_403_관리자면_200() throws Exception {
        given(userService.search(any())).willReturn(PageResponse.of(List.of(), 0, 20, 0));

        mockMvc.perform(get("/api/v1/users"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(accessToken())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/users").param("name", "홍").param("withdrawn", "true")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminAccessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void 일반_사용자도_내_정보는_조회할_수_있다() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, bearer(accessToken())))
                .andExpect(status().isOk());
    }

    @Test
    void 회원_목록_검색_조건이_잘못되면_400() throws Exception {
        mockMvc.perform(get("/api/v1/users").param("size", "101")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminAccessToken())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    // ---------- 이벤트 ----------

    @Test
    void 이벤트_목록과_다음_이벤트는_비로그인으로_조회할_수_있다() throws Exception {
        given(eventService.search(any())).willReturn(PageResponse.of(List.of(), 0, 20, 0));

        mockMvc.perform(get("/api/v1/events"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/events/upcoming"))
                .andExpect(status().isOk());
    }

    @Test
    void 이벤트_단건_조회는_비로그인이면_401() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 이벤트_단건_조회는_일반_사용자면_403_관리자면_200() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID).header(HttpHeaders.AUTHORIZATION, bearer(accessToken())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/events/" + EVENT_ID).header(HttpHeaders.AUTHORIZATION, bearer(adminAccessToken())))
                .andExpect(status().isOk());
    }

    @Test
    void 이벤트_삭제는_일반_사용자면_403() throws Exception {
        mockMvc.perform(delete("/api/v1/events/" + EVENT_ID).header(HttpHeaders.AUTHORIZATION, bearer(accessToken())))
                .andExpect(status().isForbidden());
    }

    // ---------- 로그인 ----------

    @Test
    void 로그인에_성공하면_두_토큰을_발급하고_access로만_인증된다() throws Exception {
        MvcResult result = mockMvc.perform(login("""
                        {"email":"user@kift.io","password":"password1!"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString())
                .andReturn();

        var data = objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
        String accessToken = data.get("accessToken").asString();
        String refreshToken = data.get("refreshToken").asString();

        Claims access = jwtUtil.parseAccessToken(accessToken);
        Claims refresh = jwtUtil.parseRefreshToken(refreshToken);
        assertThat(access.getSubject()).isEqualTo(EMAIL);
        assertThat(refresh.getSubject()).isEqualTo(EMAIL);
        assertThat(refresh.get(JWTUtil.CLAIM_TYPE, String.class)).isEqualTo("refresh");
        assertThat(refresh).doesNotContainKeys(JWTUtil.CLAIM_NAME, JWTUtil.CLAIM_NICKNAME, JWTUtil.CLAIM_ROLE);
        assertThat(lifetime(access)).isEqualTo(Duration.ofMinutes(10));
        assertThat(lifetime(refresh)).isEqualTo(Duration.ofMinutes(360));

        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(accessToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(refreshToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_TOKEN"));
    }

    @Test
    void 만료된_토큰이_헤더에_있어도_로그인할_수_있다() throws Exception {
        mockMvc.perform(login("""
                        {"email":"user@kift.io","password":"password1!"}
                        """).header(HttpHeaders.AUTHORIZATION, bearer(expiredToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString());
    }

    @Test
    void 비밀번호가_틀리면_401_LOGIN_FAILED() throws Exception {
        mockMvc.perform(login("""
                        {"email":"user@kift.io","password":"wrong-password"}
                        """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("LOGIN_FAILED"));
    }

    @Test
    void 없는_계정도_같은_응답_401_LOGIN_FAILED() throws Exception {
        mockMvc.perform(login("""
                        {"email":"nobody@kift.io","password":"password1!"}
                        """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.error.message").value("이메일 또는 비밀번호가 올바르지 않습니다."));
    }

    @Test
    void 로그인_중_사용자_조회에서_내부_오류가_나면_500() throws Exception {
        // DaoAuthenticationProvider 가 이 예외를 InternalAuthenticationServiceException 으로 감싼다
        given(userRepository.findByEmailAndDeletedFalse(EMAIL)).willThrow(new IllegalStateException("DB connection failed"));

        mockMvc.perform(login("""
                        {"email":"user@kift.io","password":"password1!"}
                        """))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));
    }

    @Test
    void refresh_저장에_실패하면_로그인_토큰을_반환하지_않는다() throws Exception {
        doThrow(new DataAccessResourceFailureException("DB unavailable"))
                .when(refreshTokenStore).save(eq(1L), anyString(), any());

        mockMvc.perform(login("""
                        {"email":"user@kift.io","password":"password1!"}
                        """))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void 로그인_body_가_잘못되면_400_INVALID_LOGIN_REQUEST() throws Exception {
        mockMvc.perform(login("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("INVALID_LOGIN_REQUEST"));

        mockMvc.perform(login("""
                        {"email":"user@kift.io"}
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("INVALID_LOGIN_REQUEST"));
    }

    @Test
    void GET_로그인은_로그인_필터가_처리하지_않는다() throws Exception {
        // 로그인 필터를 거치지 않고 DispatcherServlet 까지 가서, 매핑이 없으므로 404 (수정 전에는 500)
        mockMvc.perform(get("/api/v1/auth/login"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    // ---------- Access Token 재발급 ----------

    @Test
    void access_만료_후_로그인에서_받은_refresh로_재발급해_내_정보를_다시_조회한다() throws Exception {
        String refresh = loginRefresh();
        given(refreshTokenStore.consume(1L, refresh)).willReturn(true);

        // 10분을 기다리지 않고 같은 회원의 만료된 Access Token으로 실패 응답을 재현한다.
        String expired = expiredToken();
        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(expired)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));

        UserEntity updated = UserEntity.createAdmin(EMAIL, "hashed", "김회원", "새닉네임", "01012345678");
        ReflectionTestUtils.setField(updated, "id", 1L);
        given(userRepository.findByEmailAndDeletedFalse(EMAIL)).willReturn(Optional.of(updated));
        MvcResult result = mockMvc.perform(reissue(refresh).header(HttpHeaders.AUTHORIZATION, bearer(expired)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString())
                .andReturn();

        var data = objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
        String access = data.get("accessToken").asString();
        String nextRefresh = data.get("refreshToken").asString();
        assertThat(nextRefresh).isNotEqualTo(refresh);
        Claims next = jwtUtil.parseRefreshToken(nextRefresh);
        assertThat(next.getSubject()).isEqualTo(EMAIL);
        assertThat(next.getExpiration()).isEqualTo(jwtUtil.parseRefreshToken(refresh).getExpiration());
        verify(refreshTokenStore).save(1L, nextRefresh, next.getExpiration().toInstant());
        Claims claims = jwtUtil.parseAccessToken(access);
        assertThat(claims.getSubject()).isEqualTo(EMAIL);
        assertThat(claims.get(JWTUtil.CLAIM_NAME)).isEqualTo("김회원");
        assertThat(claims.get(JWTUtil.CLAIM_NICKNAME)).isEqualTo("새닉네임");
        assertThat(claims.get(JWTUtil.CLAIM_ROLE)).isEqualTo("ADMIN");
        assertThat(lifetime(claims)).isEqualTo(Duration.ofMinutes(10));
        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(access)))
                .andExpect(status().isOk());
    }

    @Test
    void 서명이_유효해도_로그인으로_저장되지_않은_refresh는_거부한다() throws Exception {
        assertReissueRejected(jwtUtil.createRefreshToken(EMAIL));
    }

    @Test
    void 한_번_사용한_refresh로_다시_요청하면_두_토큰_모두_발급되지_않는다() throws Exception {
        String refresh = loginRefresh();
        given(refreshTokenStore.consume(1L, refresh)).willReturn(true, false);
        mockMvc.perform(reissue(refresh))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.refreshToken").isString());
        assertReissueRejected(refresh);
    }

    @Test
    void 재발급_요청에_refresh가_없거나_공백이면_400() throws Exception {
        for (String body : List.of("{}", "{\"refreshToken\":\"  \"}")) {
            mockMvc.perform(post("/api/v1/auth/reissue").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
        verifyNoInteractions(userRepository, refreshTokenStore);
    }

    @Test
    void 만료_서명변조_타입오류_형식오류는_회원조회_전에_거부한다() throws Exception {
        String refresh = jwtUtil.createRefreshToken(EMAIL);
        int start = refresh.lastIndexOf('.') + 1;
        String tampered = refresh.substring(0, start) + (refresh.charAt(start) == 'A' ? 'B' : 'A')
                + refresh.substring(start + 1);

        for (String token : List.of(expiredToken("refresh"), tampered, accessToken(), "broken")) {
            assertReissueRejected(token);
        }
        verifyNoInteractions(userRepository, refreshTokenStore);
    }

    @Test
    void 탈퇴한_회원의_refresh는_거부한다() throws Exception {
        String refresh = jwtUtil.createRefreshToken(EMAIL);
        given(userRepository.findByEmailAndDeletedFalse(EMAIL)).willReturn(Optional.empty());
        assertReissueRejected(refresh);
        verifyNoInteractions(refreshTokenStore);
    }

    @Test
    void 기존_refresh_회수_중_장애가_발생하면_재발급하지_않는다() throws Exception {
        String refresh = jwtUtil.createRefreshToken(EMAIL);
        given(refreshTokenStore.consume(1L, refresh))
                .willThrow(new DataAccessResourceFailureException("DB unavailable"));
        mockMvc.perform(reissue(refresh))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void 재발급_중_회원조회_장애를_토큰_오류로_처리하지_않는다() throws Exception {
        given(userRepository.findByEmailAndDeletedFalse(EMAIL)).willThrow(new IllegalStateException("DB unavailable"));
        mockMvc.perform(reissue(jwtUtil.createRefreshToken(EMAIL)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // ---------- 로그아웃 ----------

    @Test
    void access가_만료되어도_본문의_refresh로_로그아웃할_수_있다() throws Exception {
        String refresh = jwtUtil.createRefreshToken(EMAIL);
        given(refreshTokenStore.revoke(refresh)).willReturn(true);
        String expired = expiredToken();

        mockMvc.perform(logout(refresh).header(HttpHeaders.AUTHORIZATION, bearer(expired)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"success\":true}"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verify(refreshTokenStore).revoke(refresh);
        verifyNoInteractions(userRepository);

        mockMvc.perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, bearer(expired)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));
    }

    @Test
    void 만료되거나_등록되지_않은_refresh도_동일한_로그아웃_응답을_받는다() throws Exception {
        for (String token : List.of(expiredToken("refresh"), jwtUtil.createRefreshToken(EMAIL), "unknown")) {
            mockMvc.perform(logout(token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data").doesNotExist());
            verify(refreshTokenStore).revoke(token);
        }
        verifyNoInteractions(userRepository);
    }

    @Test
    void 로그아웃_본문이_잘못되면_저장소를_호출하지_않는다() throws Exception {
        for (String body : List.of("{}", "{\"refreshToken\":null}", "{\"refreshToken\":\"  \"}")) {
            mockMvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        }
        mockMvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_JSON"));
        verifyNoInteractions(userRepository, refreshTokenStore);
    }

    @Test
    void 저장소_장애가_나면_로그아웃_성공으로_응답하지_않는다() throws Exception {
        String refresh = jwtUtil.createRefreshToken(EMAIL);
        given(refreshTokenStore.revoke(refresh)).willThrow(new DataAccessResourceFailureException("DB unavailable"));

        mockMvc.perform(logout(refresh))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));
    }

    // ---------- helpers ----------

    private MockHttpServletRequestBuilder logout(String token) {
        return post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("refreshToken", token)));
    }

    private String loginRefresh() throws Exception {
        MvcResult result = mockMvc.perform(login("""
                        {"email":"user@kift.io","password":"password1!"}
                        """))
                .andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).at("/data/refreshToken").asString();
    }

    private MockHttpServletRequestBuilder reissue(String token) {
        return post("/api/v1/auth/reissue").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("refreshToken", token)));
    }

    private void assertReissueRejected(String token) throws Exception {
        mockMvc.perform(reissue(token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    private static Duration lifetime(Claims claims) {
        return Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant());
    }

    private MockHttpServletRequestBuilder login(String body) {
        return post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String accessToken() {
        return jwtUtil.createAccessToken(EMAIL, "홍길동", "길동", "USER");
    }

    private String adminAccessToken() {
        return jwtUtil.createAccessToken(ADMIN_EMAIL, "관리자", "관리", "ADMIN");
    }

    private static String expiredToken() {
        return expiredToken("access");
    }

    private static String expiredToken(String type) {
        return Jwts.builder()
                .subject(EMAIL)
                .claim("type", type)
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
