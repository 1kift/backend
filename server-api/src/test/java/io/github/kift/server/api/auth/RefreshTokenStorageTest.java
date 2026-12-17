package io.github.kift.server.api.auth;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.domain.auth.entity.RefreshTokenEntity;
import io.github.kift.domain.auth.repository.RefreshTokenRepository;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.dto.LoginResponse;
import io.github.kift.server.api.auth.dto.ReissueResponse;
import io.github.kift.server.api.auth.service.RefreshTokenStore;
import io.github.kift.server.api.order.concurrency.support.MySqlContainerTestSupport;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@AutoConfigureMockMvc
class RefreshTokenStorageTest extends MySqlContainerTestSupport {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @MockitoSpyBean JWTUtil jwtUtil;
    @Autowired RefreshTokenStore store;
    @Autowired RefreshTokenRepository tokens;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        tokens.deleteAllInBatch();
    }

    @Test
    void 로그인하면_해시와_회원_ID와_JWT의_만료시각이_저장된다() throws Exception {
        assertStoredTokens(login());
    }

    @Test
    void 같은_회원의_A만_회수하면_A는_거부되고_B는_계속_사용된다() throws Exception {
        String a = login();
        String b = login();
        assertThat(tokens.count()).isEqualTo(2);

        assertThat(store.revoke(a)).isTrue();
        assertThat(store.revoke(a)).isFalse();
        assertThat(tokens.count()).isEqualTo(1);
        assertRejected(a);
        reissue(b).andExpect(status().isOk()).andExpect(jsonPath("$.data.accessToken").isString());
    }

    @Test
    void A를_B로_교체하면_A는_재사용할_수_없고_최신_토큰으로_로그아웃한다() throws Exception {
        String a = login();
        String b = rotate(a);
        assertThat(b).isNotEqualTo(a);
        assertThat(tokens.count()).isEqualTo(1);
        assertRejected(a);

        logout(a);
        String c = rotate(b);
        assertThat(c).isNotIn(a, b);
        assertRejected(b);
        assertThat(tokens.count()).isEqualTo(1);

        logout(c);
        assertThat(tokens.count()).isZero();
        assertRejected(c);
    }

    @RepeatedTest(value = 10, name = RepeatedTest.LONG_DISPLAY_NAME)
    void 같은_refresh로_동시에_5번_재발급하면_한_번만_성공하고_새_토큰_둘_다_사용된다() throws Exception {
        String original = login();
        var successes = new ArrayList<ResultActions>();
        for (ResultActions result : reissueConcurrently(Collections.nCopies(5, original))) {
            if (result.andReturn().getResponse().getStatus() == 200) {
                successes.add(result);
            } else {
                assertRejected(result);
            }
        }

        assertThat(successes).hasSize(1);
        ReissueResponse issued = readReissue(successes.getFirst());
        assertStoredTokens(issued.refreshToken());
        assertRejected(original);

        assertMyInfo(issued.accessToken());
        String next = rotate(issued.refreshToken());
        assertRejected(issued.refreshToken());
        assertStoredTokens(next);
    }

    @Test
    void 휴대폰에서_재발급하고_로그아웃해도_PC의_내_정보_조회와_재발급은_유지된다() throws Exception {
        LoginResponse phone = loginTokens();
        LoginResponse pc = loginTokens();
        assertThat(jwtUtil.parseAccessToken(phone.accessToken()).getId())
                .isNotBlank().isNotEqualTo(jwtUtil.parseAccessToken(pc.accessToken()).getId());
        assertStoredTokens(phone.refreshToken(), pc.refreshToken());
        assertMyInfo(phone.accessToken());

        ReissueResponse nextPhone = readReissue(reissue(phone.refreshToken()));
        assertRejected(phone.refreshToken());
        assertStoredTokens(nextPhone.refreshToken(), pc.refreshToken());
        assertMyInfo(pc.accessToken());

        assertIndependentLogout(nextPhone, pc.accessToken(), pc.refreshToken());
    }

    @RepeatedTest(value = 10, name = RepeatedTest.LONG_DISPLAY_NAME)
    void 휴대폰과_PC가_각자_동시에_재발급하면_둘_다_성공하고_PC만_로그아웃할_수_있다() throws Exception {
        LoginResponse phone = loginTokens();
        LoginResponse pc = loginTokens();
        var responses = reissueConcurrently(List.of(phone.refreshToken(), pc.refreshToken()));

        // invokeAll은 요청을 제출한 순서대로 결과를 돌려준다.
        ReissueResponse nextPhone = readReissue(responses.getFirst());
        ReissueResponse nextPc = readReissue(responses.getLast());
        assertRejected(phone.refreshToken());
        assertRejected(pc.refreshToken());
        assertStoredTokens(nextPhone.refreshToken(), nextPc.refreshToken());
        assertMyInfo(nextPc.accessToken());

        assertIndependentLogout(nextPc, nextPhone.accessToken(), nextPhone.refreshToken());
    }

    @Test
    void 남은_시간이_5분이면_두_번_교체해도_JWT와_DB의_만료_시각은_그대로다() throws Exception {
        String email = "user1@gmail.com";
        Long userId = users.findByEmailAndDeletedFalse(email).orElseThrow().getId();
        Instant deadline = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(300);
        String a = jwtUtil.createRefreshToken(email, deadline);
        store.save(userId, a, deadline);

        String b = rotate(a);
        String c = rotate(b);
        assertThat(jwtUtil.parseRefreshToken(b).getExpiration().toInstant()).isEqualTo(deadline);
        assertThat(jwtUtil.parseRefreshToken(c).getExpiration().toInstant()).isEqualTo(deadline);
        assertThat(tokens.findAll()).singleElement().satisfies(row -> assertThat(row.getExpiresAt()).isEqualTo(deadline));
    }

    @Test
    void 교체할_토큰_저장에_실패하면_기존_토큰_삭제도_롤백된다() throws Exception {
        String original = login();
        String other = login();
        // 한 번만 이미 저장된 값을 발급해 MySQL의 token_hash 고유 제약 위반을 일으킨다.
        doReturn(other).doCallRealMethod().when(jwtUtil).createRefreshToken(anyString(), any(Instant.class));

        reissue(original)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.data").doesNotExist());
        assertThat(tokens.count()).isEqualTo(2);

        rotate(original);
        assertRejected(original);
        rotate(other);
        assertThat(tokens.count()).isEqualTo(2);
    }

    @Test
    void A를_두_번_로그아웃해도_B는_남고_A의_기존_access는_만료_전까지_유효하다() throws Exception {
        LoginResponse a = loginTokens();
        String b = login();
        assertThat(tokens.count()).isEqualTo(2);

        for (int i = 0; i < 2; i++) {
            logout(a.refreshToken());
            assertThat(tokens.count()).isEqualTo(1);
            assertRejected(a.refreshToken());
        }
        reissue(b).andExpect(status().isOk()).andExpect(jsonPath("$.data.accessToken").isString());
        mvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + a.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void 로그아웃에_access를_잘못_보내도_저장된_refresh는_삭제되지_않는다() throws Exception {
        LoginResponse login = loginTokens();
        logout(login.accessToken());
        assertThat(tokens.count()).isEqualTo(1);
        reissue(login.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void DB에서_만료된_행은_정리_전에도_거부하고_정리할_때_유효한_행은_남긴다() throws Exception {
        String expired = login();
        jdbc.update("update refresh_token set expires_at = current_timestamp - interval 1 minute");
        String active = login();

        assertRejected(expired);
        assertThat(tokens.count()).isEqualTo(2);
        store.deleteExpired();
        assertThat(tokens.count()).isEqualTo(1);
        reissue(active).andExpect(status().isOk());
    }

    @Test
    void 토큰_해시가_일치해도_저장된_회원이_다르면_거부한다() throws Exception {
        String refresh = login();
        Long otherId = users.findByEmailAndDeletedFalse("admin1@gmail.com").orElseThrow().getId();
        jdbc.update("update refresh_token set user_id = ?", otherId);
        assertRejected(refresh);
    }

    private void assertIndependentLogout(ReissueResponse leaving, String otherAccess, String otherRefresh)
            throws Exception {
        logout(leaving.refreshToken());
        assertRejected(leaving.refreshToken());
        assertStoredTokens(otherRefresh);
        // 로그아웃은 이미 발급된 Access의 만료 시각을 바꾸지 않는다.
        assertMyInfo(leaving.accessToken());
        assertMyInfo(otherAccess);

        ReissueResponse remaining = readReissue(reissue(otherRefresh));
        assertRejected(otherRefresh);
        assertStoredTokens(remaining.refreshToken());
        assertMyInfo(remaining.accessToken());

        logout(remaining.refreshToken());
        assertRejected(remaining.refreshToken());
        assertThat(tokens.count()).isZero();
    }

    private void assertMyInfo(String access) throws Exception {
        mvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.email").value("user1@gmail.com"));
    }

    private List<ResultActions> reissueConcurrently(List<String> originals) throws Exception {
        // 모든 요청이 실제 JWT 검증을 마친 뒤에만 DB에서 교체를 시도한다.
        CountDownLatch verified = new CountDownLatch(originals.size());
        doAnswer(invocation -> {
            var claims = invocation.callRealMethod();
            verified.countDown();
            if (!verified.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("모든 재발급 요청이 JWT 검증을 마치지 못했습니다.");
            }
            return claims;
        }).when(jwtUtil).parseRefreshToken(anyString());

        List<Callable<ResultActions>> requests = new ArrayList<>();
        for (String original : originals) {
            requests.add(() -> reissue(original));
        }
        var results = new ArrayList<ResultActions>();
        try (var executor = Executors.newFixedThreadPool(requests.size())) {
            var responses = executor.invokeAll(requests, 30, TimeUnit.SECONDS);
            for (var response : responses) {
                results.add(response.get());
            }
        }
        assertThat(verified.getCount()).isZero();
        return results;
    }

    private void assertStoredTokens(String... refreshTokens) throws NoSuchAlgorithmException {
        Long userId = users.findByEmailAndDeletedFalse("user1@gmail.com").orElseThrow().getId();
        var expected = new ArrayList<Tuple>();
        for (String refresh : refreshTokens) {
            var claims = jwtUtil.parseRefreshToken(refresh);
            assertThat(claims.getSubject()).isEqualTo("user1@gmail.com");
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(refresh.getBytes(StandardCharsets.UTF_8));
            expected.add(Tuple.tuple(userId, HexFormat.of().formatHex(digest), claims.getExpiration().toInstant()));
        }
        assertThat(tokens.findAll())
                .extracting(RefreshTokenEntity::getUserId, RefreshTokenEntity::getTokenHash,
                        RefreshTokenEntity::getExpiresAt)
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    private String login() throws Exception {
        return loginTokens().refreshToken();
    }

    private LoginResponse loginTokens() throws Exception {
        var result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"user1@gmail.com","password":"asdf1234"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        var data = objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
        return objectMapper.treeToValue(data, LoginResponse.class);
    }

    private void logout(String token) throws Exception {
        mvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("refreshToken", token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    private ResultActions reissue(String token) throws Exception {
        return mvc.perform(post("/api/v1/auth/reissue")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("refreshToken", token))));
    }

    private String rotate(String token) throws Exception {
        return readReissue(reissue(token)).refreshToken();
    }

    private ReissueResponse readReissue(ResultActions response) throws Exception {
        var result = response
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accessToken").isString())
                .andExpect(jsonPath("$.data.refreshToken").isString())
                .andReturn();
        var data = objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
        return objectMapper.treeToValue(data, ReissueResponse.class);
    }

    private void assertRejected(String token) throws Exception {
        assertRejected(reissue(token));
    }

    private void assertRejected(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }
}
