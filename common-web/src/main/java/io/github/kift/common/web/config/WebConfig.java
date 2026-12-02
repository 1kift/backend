package io.github.kift.common.web.config;

import io.github.kift.common.web.handler.GlobalExceptionHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * common-web 모듈의 진입점.
 * 각 서버(server-api, server-chat)에서 {@code @Import(CommonWebConfig.class)} 로 가져다 쓴다.
 * (JwtConfig, JpaConfig 와 같은 방식)
 */
@Configuration
@Import(GlobalExceptionHandler.class)
public class WebConfig {
}
