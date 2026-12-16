package com.sentinelai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentinelai.repository.ApiKeyRepository;
import com.sentinelai.security.ApiKeyAuthenticationFilter;
import com.sentinelai.security.ApiKeyHasher;
import com.sentinelai.security.RateLimitFilter;
import com.sentinelai.security.RateLimiterService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Stateless API-key security configuration.
 *
 * <p>All requests are denied by default except health checks and the proxy API. The proxy API
 * requires a valid active API key authenticated by {@link ApiKeyAuthenticationFilter}.</p>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String UNAUTHORIZED_DETAIL = "Missing or invalid API key";

    /**
     * Suppresses Spring Boot's default in-memory user and generated password warning;
     * this service authenticates exclusively via API keys.
     */
    @Bean
    public AuthenticationManager authenticationManager() {
        return authentication -> {
            throw new BadCredentialsException("API key authentication is required");
        };
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   ApiKeyRepository apiKeyRepository,
                                                   ApiKeyHasher apiKeyHasher,
                                                   RateLimiterService rateLimiterService,
                                                   ObjectMapper objectMapper) throws Exception {
        ApiKeyAuthenticationFilter apiKeyAuthenticationFilter =
                new ApiKeyAuthenticationFilter(apiKeyRepository, apiKeyHasher, objectMapper);
        RateLimitFilter rateLimitFilter = new RateLimitFilter(rateLimiterService, objectMapper);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers("/api/v1/proxy/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((request, response, authException) ->
                                writeProblem(response, objectMapper, HttpStatus.UNAUTHORIZED, "Unauthorized", "Missing or invalid API key"))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeProblem(response, objectMapper, HttpStatus.FORBIDDEN, "Forbidden", "Access denied")))
                .addFilterBefore(apiKeyAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(rateLimitFilter, ApiKeyAuthenticationFilter.class);

        return http.build();
    }

    private void writeProblem(HttpServletResponse response,
                              ObjectMapper objectMapper,
                              HttpStatus status,
                              String title,
                              String detail) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), problem);
    }

}
