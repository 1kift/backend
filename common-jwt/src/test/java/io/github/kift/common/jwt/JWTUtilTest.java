package io.github.kift.common.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JWTUtilTest {

    static final String SECRET = "a2lmdC10ZXN0LXNlY3JldC1rZXktMDEyMzQ1Njc4OWFiY2RlZg==";
    static final String OTHER_SECRET = "YW5vdGhlci1zZWNyZXQta2V5LTAxMjM0NTY3ODlhYmNkZWZnaA==";

    private final JWTUtil jwtUtil = new JWTUtil(new JwtProperties(30, 60, SECRET));

    @Test
    void access_토큰을_생성하고_파싱한다() {
        String token = jwtUtil.createAccessToken("user@kift.io", "홍길동", "길동", "USER");

        Claims claims = jwtUtil.parseAccessToken(token);

        assertThat(claims.getSubject()).isEqualTo("user@kift.io");
        assertThat(claims.get(JWTUtil.CLAIM_TYPE, String.class)).isEqualTo(JWTUtil.TYPE_ACCESS);
        assertThat(claims.get(JWTUtil.CLAIM_NAME, String.class)).isEqualTo("홍길동");
        assertThat(claims.get(JWTUtil.CLAIM_NICKNAME, String.class)).isEqualTo("길동");
        assertThat(claims.get(JWTUtil.CLAIM_ROLE, String.class)).isEqualTo("USER");
        assertThat(claims.getExpiration()).isAfter(new Date());
    }

    @Test
    void refresh_토큰은_access_토큰으로_사용할_수_없다() {
        String refreshToken = jwtUtil.createRefreshToken("user@kift.io");

        assertThatThrownBy(() -> jwtUtil.parseAccessToken(refreshToken))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void refresh_검증은_로그인_회원의_이메일을_반환하고_access는_거부한다() {
        String refresh = jwtUtil.createRefreshToken("user@kift.io");
        String access = jwtUtil.createAccessToken("user@kift.io", "홍길동", "길동", "USER");

        assertThat(jwtUtil.parseRefreshToken(refresh).getSubject()).isEqualTo("user@kift.io");
        assertThatThrownBy(() -> jwtUtil.parseRefreshToken(access)).isInstanceOf(JwtException.class);
    }

    @Test
    void 만료시각이나_회원정보가_없는_refresh는_거부한다() {
        var key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET));
        String noExpiration = Jwts.builder().subject("user@kift.io")
                .claim(JWTUtil.CLAIM_TYPE, JWTUtil.TYPE_REFRESH).signWith(key).compact();
        String noSubject = Jwts.builder().expiration(Date.from(Instant.now().plusSeconds(60)))
                .claim(JWTUtil.CLAIM_TYPE, JWTUtil.TYPE_REFRESH).signWith(key).compact();

        assertThatThrownBy(() -> jwtUtil.parseRefreshToken(noExpiration)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> jwtUtil.parseRefreshToken(noSubject)).isInstanceOf(JwtException.class);
    }

    @Test
    void 다른_키로_서명한_토큰은_거부한다() {
        JWTUtil other = new JWTUtil(new JwtProperties(30, 60, OTHER_SECRET));
        String forged = other.createAccessToken("user@kift.io", "홍길동", "길동", "ADMIN");

        assertThatThrownBy(() -> jwtUtil.parseAccessToken(forged))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void 서명_없는_토큰은_거부한다() {
        String unsigned = Jwts.builder()
                .subject("user@kift.io")
                .claim(JWTUtil.CLAIM_TYPE, JWTUtil.TYPE_ACCESS)
                .compact();

        assertThatThrownBy(() -> jwtUtil.parseAccessToken(unsigned))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void 만료된_토큰은_ExpiredJwtException() {
        String expired = Jwts.builder()
                .subject("user@kift.io")
                .claim(JWTUtil.CLAIM_TYPE, JWTUtil.TYPE_ACCESS)
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();

        assertThatThrownBy(() -> jwtUtil.parseAccessToken(expired))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void type_claim_이_없는_토큰은_거부한다() {
        // 수정 전 형식(subject=accessToken, email claim)의 토큰
        String legacy = Jwts.builder()
                .subject("accessToken")
                .claim("email", "user@kift.io")
                .expiration(Date.from(Instant.now().plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();

        assertThatThrownBy(() -> jwtUtil.parseAccessToken(legacy))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void 형식이_잘못된_토큰은_거부한다() {
        assertThatThrownBy(() -> jwtUtil.parseAccessToken("not.a.jwt"))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> jwtUtil.parseAccessToken(""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 시크릿이_없으면_시작할_수_없다() {
        assertThatThrownBy(() -> new JWTUtil(new JwtProperties(30, 60, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JWTUtil(new JwtProperties(30, 60, " ")))
                .isInstanceOf(IllegalStateException.class);
    }
}
