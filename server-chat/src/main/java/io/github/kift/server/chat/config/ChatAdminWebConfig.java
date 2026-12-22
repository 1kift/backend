package io.github.kift.server.chat.config;

import io.github.kift.server.chat.security.ChatAdminAuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class ChatAdminWebConfig implements WebMvcConfigurer {

    private final ChatAdminAuthInterceptor adminAuth;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminAuth).addPathPatterns("/api/v1/admin/chats/**");
    }

}
