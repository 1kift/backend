package io.github.kift.server.api.config;

import io.github.kift.common.security.filter.JWTVerificationFilter;
import io.github.kift.common.security.filter.SecurityExceptionHandlingFilter;
import io.github.kift.common.security.jwt.JWTUtil;
import io.github.kift.server.api.auth.filter.JWTAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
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
    @Order(1)
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   AuthenticationManager authenticationManager,
                                                   UserDetailsService userDetailsService,
                                                   JWTUtil jwtUtil,
                                                   ObjectMapper objectMapper) {

        http.securityMatcher("/api/**")
                .userDetailsService(userDetailsService)
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize ->
                        authorize
                                .requestMatchers("/api/v1/auth/**").permitAll()
                                .anyRequest().authenticated());

        JWTAuthenticationFilter authFilter = new JWTAuthenticationFilter(authenticationManager, jwtUtil, objectMapper);
        JWTVerificationFilter verityFilter = new JWTVerificationFilter(jwtUtil, userDetailsService);
        SecurityExceptionHandlingFilter exceptionFilter = new SecurityExceptionHandlingFilter(objectMapper);

        http.addFilterAt(authFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(verityFilter, JWTAuthenticationFilter.class)
            .addFilterBefore(exceptionFilter, JWTVerificationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.asList("*"));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList("*"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
//        source.registerCorsConfiguration("/member/checkEmail", configuration);

        return source;
    }

}
