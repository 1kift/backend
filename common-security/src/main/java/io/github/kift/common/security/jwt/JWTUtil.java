package io.github.kift.common.security.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * JWT 생성/파싱만 담당한다. (domain 모듈을 모른다)
 * Bean 등록은 {@link io.github.kift.common.security.config.JwtConfig} 에서 한다.
 *
 * <pre>
 * 토큰 구조
 *   sub  : 사용자 email
 *   type : "access" | "refresh"  (refresh 토큰으로 API 를 호출하지 못하도록 구분)
 *   name, nickname, role : access 토큰에만 포함
 * </pre>
 */
public class JWTUtil {

    public static final String CLAIM_TYPE = "type";
    public static final String CLAIM_NAME = "name";
    public static final String CLAIM_NICKNAME = "nickname";
    public static final String CLAIM_ROLE = "role";

    static final String TYPE_ACCESS = "access";
    static final String TYPE_REFRESH = "refresh";

    private final Duration accessExp;
    private final Duration refreshExp;
    private final SecretKey key;
    private final JwtParser parser;

    public JWTUtil(JwtProperties props) {
        if (props.secretKey() == null || props.secretKey().isBlank()) {
            throw new IllegalStateException("kift.jwt.secret-key 가 설정되지 않았습니다.");
        }
        if (props.accessExpMin() <= 0 || props.refreshExpMin() <= 0) {
            throw new IllegalStateException("kift.jwt.access-exp-min, refresh-exp-min 은 0보다 커야 합니다.");
        }

        this.accessExp = Duration.ofMinutes(props.accessExpMin());
        this.refreshExp = Duration.ofMinutes(props.refreshExpMin());
        this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(props.secretKey()));
        // 서명 검증은 이 key(HMAC) 로만 한다. 서명 없는 토큰(alg=none)은 parseSignedClaims 에서 거부된다.
        this.parser = Jwts.parser().verifyWith(key).build();
    }

    // nickname 은 DB 가 없는 server-chat 이 채팅 작성자 표시에 쓴다.
    public String createAccessToken(String email, String name, String nickname, String role) {
        return create(email, TYPE_ACCESS, accessExp,
                Map.of(CLAIM_NAME, name, CLAIM_NICKNAME, nickname, CLAIM_ROLE, role));
    }

    public String createRefreshToken(String email) {
        return create(email, TYPE_REFRESH, refreshExp, Map.of());
    }

    private String create(String email, String type, Duration exp, Map<String, Object> extraClaims) {
        Instant now = Instant.now();
        return Jwts.builder()
                .claims(extraClaims)
                .subject(email)
                .claim(CLAIM_TYPE, type)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(exp)))
                .signWith(key)
                .compact();
    }

    /**
     * access 토큰을 검증하고 claims 를 돌려준다.
     * 서명 불일치, 만료, 형식 오류, access 가 아닌 토큰(refresh 등)이면 {@link JwtException} 을 던진다.
     * ({@link io.jsonwebtoken.ExpiredJwtException} 으로 만료 여부를 구분할 수 있다)
     */
    public Claims parseAccessToken(String token) {
        return parse(token, TYPE_ACCESS);
    }

    private Claims parse(String token, String expectedType) {
        Claims claims = parser.parseSignedClaims(token).getPayload();

        if (!expectedType.equals(claims.get(CLAIM_TYPE, String.class))) {
            throw new JwtException("토큰 타입이 올바르지 않습니다. expected=" + expectedType);
        }
        if (claims.getSubject() == null || claims.getSubject().isBlank()) {
            throw new JwtException("토큰에 subject 가 없습니다.");
        }
        return claims;
    }
}
