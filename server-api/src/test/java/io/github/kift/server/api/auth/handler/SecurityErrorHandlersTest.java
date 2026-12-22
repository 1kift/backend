package io.github.kift.server.api.auth.handler;

import io.github.kift.server.api.auth.exception.SecurityErrorCode;
import io.github.kift.server.api.auth.filter.JWTVerificationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityErrorHandlersTest {

    private final ObjectMapper objectMapper = new JsonMapper();
    private final SecurityResponseWriter writer = new SecurityResponseWriter(objectMapper);
    private final JwtAuthenticationEntryPoint entryPoint = new JwtAuthenticationEntryPoint(writer);
    private final JwtAccessDeniedHandler accessDeniedHandler = new JwtAccessDeniedHandler(writer);

    @Test
    void 인증_정보가_없으면_401_UNAUTHORIZED() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(new MockHttpServletRequest(), response, new InsufficientAuthenticationException("x"));

        JsonNode body = assertJson(response, 401);
        assertThat(body.get("success").asBoolean()).isFalse();
        assertThat(body.at("/error/code").asString()).isEqualTo("UNAUTHORIZED");
        assertThat(body.has("data")).isFalse();
    }

    @Test
    void 토큰_검증_실패_사유가_있으면_그_코드로_401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(JWTVerificationFilter.AUTH_ERROR_ATTRIBUTE, SecurityErrorCode.TOKEN_EXPIRED);
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(request, response, new InsufficientAuthenticationException("x"));

        JsonNode body = assertJson(response, 401);
        assertThat(body.at("/error/code").asString()).isEqualTo("TOKEN_EXPIRED");
        assertThat(body.at("/error/message").asString()).isEqualTo("토큰이 만료되었습니다.");
    }

    @Test
    void 권한이_없으면_403_FORBIDDEN() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        accessDeniedHandler.handle(new MockHttpServletRequest(), response, new AccessDeniedException("x"));

        JsonNode body = assertJson(response, 403);
        assertThat(body.at("/error/code").asString()).isEqualTo("FORBIDDEN");
    }

    private JsonNode assertJson(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getCharacterEncoding()).isEqualToIgnoringCase("UTF-8");
        return objectMapper.readTree(response.getContentAsString());
    }
}
