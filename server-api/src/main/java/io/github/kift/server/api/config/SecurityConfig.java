package io.github.kift.server.api.config;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.server.api.auth.filter.JWTAuthenticationFilter;
import io.github.kift.server.api.auth.filter.JWTVerificationFilter;
import io.github.kift.server.api.auth.handler.JwtAccessDeniedHandler;
import io.github.kift.server.api.auth.handler.JwtAuthenticationEntryPoint;
import io.github.kift.server.api.auth.handler.SecurityResponseWriter;
import io.github.kift.server.api.auth.service.AuthTokenService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;

@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // AuthenticationManager 는 자동으로 Bean 등록되지 않아서 직접 꺼내 등록해야 한다.
    // (UserDetailsService + PasswordEncoder Bean 이 있으면 DaoAuthenticationProvider 가 자동 구성됨)
    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   AuthenticationManager authenticationManager,
                                                   UserDetailsService userDetailsService,
                                                   AuthTokenService authTokenService,
                                                   JWTUtil jwtUtil,
                                                   ObjectMapper objectMapper) {

        // 필터는 Bean 으로 등록하지 않는다 (서블릿 필터로 한 번 더 등록되는 것을 막기 위해, JWTVerificationFilter 주석 참고)
        SecurityResponseWriter responseWriter = new SecurityResponseWriter(objectMapper);
        JWTAuthenticationFilter loginFilter =
                new JWTAuthenticationFilter(authenticationManager, authTokenService, objectMapper, responseWriter);
        JWTVerificationFilter verificationFilter = new JWTVerificationFilter(jwtUtil, userDetailsService);

        // securityMatcher 를 걸지 않는다: 모든 경로가 이 체인을 타고, 명시적으로 허용한 경로 외에는 인증이 필요하다.
        http.cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize ->
                        authorize
                                .requestMatchers("/error").permitAll()
                                // 부하 테스트 지표(health, metrics). HTTP 노출은 bench 프로필에서만 켜므로 기본 프로필에서는 404다.
                                .requestMatchers(HttpMethod.GET, "/actuator/health/**", "/actuator/metrics/**").permitAll()
                                .requestMatchers("/api/v1/auth/**").permitAll()
                                .requestMatchers(HttpMethod.POST, "/api/v1/payments/webhook").permitAll()
                                // 상품 API 는 조회를 포함해 전부 관리자 전용이다 (사용자에게는 이벤트를 통해 노출된다).
                                .requestMatchers("/api/v1/products/**").hasRole("ADMIN")
                                // 이벤트 목록과 다음 이벤트는 메인 페이지에서 쓰므로 비로그인 허용,
                                // 이벤트 결과(/{eventId}/result)는 로그인한 회원 누구나,
                                // 단건 조회(/{eventId})와 생성/수정/삭제는 관리자 전용이다. 공개·회원 경로를 먼저 적어야 한다.
                                .requestMatchers(HttpMethod.GET, "/api/v1/events", "/api/v1/events/upcoming").permitAll()
                                .requestMatchers(HttpMethod.GET, "/api/v1/events/*/result").authenticated()
                                .requestMatchers("/api/v1/events/**").hasRole("ADMIN")
                                // 회원 목록은 관리자 전용이다. /api/v1/users/me 는 아래 authenticated 로 로그인한 사용자 누구나.
                                .requestMatchers(HttpMethod.GET, "/api/v1/users").hasRole("ADMIN")
                                .anyRequest().authenticated())
                .exceptionHandling(exception ->
                        exception
                                .authenticationEntryPoint(new JwtAuthenticationEntryPoint(responseWriter))
                                .accessDeniedHandler(new JwtAccessDeniedHandler(responseWriter)))
                .addFilterAt(loginFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(verificationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.asList("*"));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList("*"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
//        source.registerCorsConfiguration("/member/checkEmail", configuration);

        return source;
    }
}
