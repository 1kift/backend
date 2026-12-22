package io.github.kift.common.web.handler;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.CommonErrorCode;
import io.github.kift.common.web.response.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void 성공_응답은_공통_포맷으로_감싼다() throws Exception {
        mockMvc.perform(get("/test/ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").value("hello"))
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void 메시지가_있으면_message_필드가_포함된다() throws Exception {
        mockMvc.perform(get("/test/ok-message"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("hello"))
                .andExpect(jsonPath("$.message").value("이미 처리된 요청입니다."));
    }

    @Test
    void 실패_응답에는_data와_message가_없다() throws Exception {
        mockMvc.perform(get("/test/boom"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.message").doesNotExist());
    }

    @Test
    void BusinessException은_ErrorCode의_상태와_코드로_응답한다() throws Exception {
        mockMvc.perform(get("/test/business"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("CONFLICT"))
                .andExpect(jsonPath("$.error.message").value("이미 처리됨"));
    }

    @Test
    void 검증_실패는_필드_에러_목록을_담는다() throws Exception {
        mockMvc.perform(post("/test/valid").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.errors[0].field").value("name"));
    }

    @Test
    void ModelAttribute_검증_실패는_필드_에러_목록을_담는다() throws Exception {
        mockMvc.perform(get("/test/search").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.errors[0].field").value("page"))
                .andExpect(jsonPath("$.error.errors[0].reason").value("0 이상"));
    }

    @Test
    void ModelAttribute_타입_변환_실패는_내부_예외_문구_대신_형식_오류_메시지() throws Exception {
        mockMvc.perform(get("/test/search").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.errors[0].field").value("page"))
                .andExpect(jsonPath("$.error.errors[0].reason").value("값의 형식이 올바르지 않습니다."));
    }

    @Test
    void 잘못된_JSON은_INVALID_JSON() throws Exception {
        mockMvc.perform(post("/test/valid").contentType(MediaType.APPLICATION_JSON).content("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_JSON"));
    }

    @Test
    void ResponseStatusException은_상태와_사유를_유지한다() throws Exception {
        mockMvc.perform(get("/test/status"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value("주문을 찾을 수 없습니다."));
    }

    @Test
    void 지원하지_않는_메서드는_405() throws Exception {
        mockMvc.perform(post("/test/ok"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void 예상치_못한_예외는_500() throws Exception {
        mockMvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));
    }

    record NameRequest(@NotBlank String name) {
    }

    record SearchRequest(@Min(value = 0, message = "0 이상") Integer page) {
    }

    @RestController
    @RequestMapping("/test")
    static class TestController {

        @GetMapping("/ok")
        ApiResponse<String> ok() {
            return ApiResponse.ok("hello");
        }

        @GetMapping("/ok-message")
        ApiResponse<String> okWithMessage() {
            return ApiResponse.ok("hello", "이미 처리된 요청입니다.");
        }

        @GetMapping("/business")
        void business() {
            throw new BusinessException(CommonErrorCode.CONFLICT, "이미 처리됨");
        }

        @PostMapping("/valid")
        void valid(@Valid @RequestBody NameRequest request) {
        }

        @GetMapping("/search")
        void search(@Valid @ModelAttribute SearchRequest request) {
        }

        @GetMapping("/status")
        void status() {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "주문을 찾을 수 없습니다.");
        }

        @GetMapping("/boom")
        void boom() {
            throw new IllegalStateException("boom");
        }
    }
}
