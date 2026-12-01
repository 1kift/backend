package io.github.kift.common.security;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Arrays;
import java.util.Date;
import java.util.Map;

@Slf4j
@Component
@EnableConfigurationProperties(JwtProperties.class)
public class JwtTokenProvider {

    private final long accessExpMin;
    private final long refreshExpMin;
    private final SecretKey key;

    public JwtTokenProvider(JwtProperties props) {
        this.accessExpMin = props.accessExpMin();
        this.refreshExpMin = props.refreshExpMin();
        this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(props.secretKey()));

        log.debug("jwt secret key: {}", Arrays.toString(key.getEncoded()));
    }

    public String createAccessToken(UserEntity user) {
        String role = (user.getRole() != null) ? user.getRole().name() : UserRole.USER.name();
        return create(
                "accessToken",
                accessExpMin,
                Map.of("loginId", user.getLoginId(), "name", user.getName(), "role", role)
        );
    }

    public String createRefreshToken(UserEntity user) {
        return create(
                "refreshToken",
                refreshExpMin,
                Map.of("loginId", user.getLoginId())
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
