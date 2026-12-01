package io.github.kift.common.security.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;

import javax.crypto.SecretKey;
import java.util.Arrays;
import java.util.Date;
import java.util.Map;

/**
 * JWT 생성/파싱만 담당한다. (domain 모듈을 모른다)
 * Bean 등록은 {@link io.github.kift.common.security.config.JwtConfig} 에서 한다.
 */
@Slf4j
public class JWTUtil {

    private final long accessExpMin;
    private final long refreshExpMin;
    private final SecretKey key;

    public JWTUtil(JwtProperties props) {
        this.accessExpMin = props.accessExpMin();
        this.refreshExpMin = props.refreshExpMin();
        this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(props.secretKey()));

        log.debug("jwt secret key: {}", Arrays.toString(key.getEncoded()));
    }

    public String createAccessToken(String email, String name, String role) {
        return create(
                "accessToken",
                accessExpMin,
                Map.of("email", email, "name", name, "role", role)
        );
    }

    public String createRefreshToken(String email) {
        return create(
                "refreshToken",
                refreshExpMin,
                Map.of("email", email)
        );
    }

    private String create(String subject, long expireMin, Map<String, Object> claims) {
        Date expireDate = new Date(System.currentTimeMillis() + 1000 * 60 * expireMin);
        return Jwts.builder()
                .subject(subject)       // 제목 설정
                .claims(claims)         // claim 추가
                .expiration(expireDate) // 만료일 설정
                .signWith(key)          // 서명 알고리즘 설정
                .compact();             // 직렬화 처리
    }

    public Claims getClaims(String jwt) {
        JwtParser parser = Jwts.parser().verifyWith(key).build(); // 다시 한 번 서명
        Jws<Claims> jws = parser.parseSignedClaims(jwt);
        return jws.getPayload();
    }
}
