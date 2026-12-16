package com.sentinelai.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Enforces per-department request rate limits on {@code /api/v1/proxy/**}.
 *
 * <p>Runs after API-key authentication; requests without an authenticated
 * {@link AuthenticatedDepartment} principal pass through untouched. API keys and request
 * bodies are never logged.</p>
 */
public class RateLimitFilter extends OncePerRequestFilter {

    public static final String RATE_LIMIT_LIMIT_HEADER = "X-RateLimit-Limit";
    public static final String RATE_LIMIT_REMAINING_HEADER = "X-RateLimit-Remaining";
    public static final String RETRY_AFTER_HEADER = "Retry-After";

    private static final String PROXY_PATH_PREFIX = "/api/v1/proxy";
    private static final String RATE_LIMITED_DETAIL = "Rate limit exceeded for department";

    private final RateLimiterService rateLimiterService;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(RateLimiterService rateLimiterService, ObjectMapper objectMapper) {
        this.rateLimiterService = rateLimiterService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.equals(PROXY_PATH_PREFIX) || path.startsWith(PROXY_PATH_PREFIX + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedDepartment department)) {
            filterChain.doFilter(request, response);
            return;
        }

        RateLimitResult result = rateLimiterService.tryConsume(department.departmentId(), department.rpmLimit());

        response.setHeader(RATE_LIMIT_LIMIT_HEADER, String.valueOf(department.rpmLimit()));
        response.setHeader(RATE_LIMIT_REMAINING_HEADER, String.valueOf(result.remainingTokens()));

        if (result.allowed()) {
            filterChain.doFilter(request, response);
            return;
        }

        response.setHeader(RETRY_AFTER_HEADER, String.valueOf(result.retryAfterSeconds()));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());

        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(
                HttpStatus.TOO_MANY_REQUESTS,
                RATE_LIMITED_DETAIL
        );
        problemDetail.setTitle("Too Many Requests");
        objectMapper.writeValue(response.getOutputStream(), problemDetail);
    }
}
