package io.github.kift.common.security.filter;

import io.github.kift.common.security.exception.SecurityErrorCode;
import io.github.kift.common.security.jwt.JWTUtil;
import io.github.kift.common.security.jwt.JwtProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

class JWTVerificationFilterTest {

    static final String SECRET = "a2lmdC10ZXN0LXNlY3JldC1rZXktMDEyMzQ1Njc4OWFiY2RlZg==";
    static final String EMAIL = "user@kift.io";

    private final JWTUtil jwtUtil = new JWTUtil(new JwtProperties(30, 60, SECRET));

    private final UserDetailsService userDetailsService = username -> {
        if (!EMAIL.equals(username)) {
            throw new UsernameNotFoundException(username);
        }
        return User.withUsername(EMAIL).password("{noop}pw").roles("USER").build();
    };

    private final JWTVerificationFilter filter = new JWTVerificationFilter(jwtUtil, userDetailsService);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 유효한_access_토큰이면_인증_정보를_설정한다() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletRequest request = requestWithToken(jwtUtil.createAccessToken(EMAIL, "홍길동", "길동", "USER"));

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(EMAIL);
        assertThat(authentication.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
        assertThat(chain.getRequest()).as("다음 필터로 넘어가야 한다").isNotNull();
    }

    @Test
    void 헤더가_없으면_인증_없이_통과한다() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletRequest request = new MockHttpServletRequest();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JWTVerificationFilter.AUTH_ERROR_ATTRIBUTE)).isNull();
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void refresh_토큰은_인증하지_않는다() throws Exception {
        assertRejected(jwtUtil.createRefreshToken(EMAIL), SecurityErrorCode.INVALID_TOKEN);
    }

    @Test
    void 만료된_토큰은_TOKEN_EXPIRED_를_남기고_통과한다() throws Exception {
        String expired = Jwts.builder()
                .subject(EMAIL)
                .claim(JWTUtil.CLAIM_TYPE, "access")
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();

        assertRejected(expired, SecurityErrorCode.TOKEN_EXPIRED);
    }

    @Test
    void 형식이_잘못된_토큰은_INVALID_TOKEN() throws Exception {
        assertRejected("garbage", SecurityErrorCode.INVALID_TOKEN);
        assertRejected("", SecurityErrorCode.INVALID_TOKEN);
    }

    @Test
    void 토큰의_사용자가_없으면_INVALID_TOKEN() throws Exception {
        assertRejected(jwtUtil.createAccessToken("deleted@kift.io", "탈퇴", "탈퇴", "USER"), SecurityErrorCode.INVALID_TOKEN);
    }

    private void assertRejected(String token, SecurityErrorCode expected) throws Exception {
        SecurityContextHolder.clearContext();
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletRequest request = requestWithToken(token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JWTVerificationFilter.AUTH_ERROR_ATTRIBUTE)).isEqualTo(expected);
        assertThat(chain.getRequest()).as("에러 응답을 쓰지 않고 다음 필터로 넘겨야 한다").isNotNull();
        assertThat(response.isCommitted()).isFalse();
    }

    private static MockHttpServletRequest requestWithToken(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return request;
    }
}
