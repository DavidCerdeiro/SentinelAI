package com.sentinelai.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentinelai.entity.ApiKey;
import com.sentinelai.entity.Department;
import com.sentinelai.repository.ApiKeyRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Authenticates {@code /api/v1/proxy/**} requests using the {@code X-API-Key} header.
 *
 * <p>Raw API keys, their hashes, and request bodies are never logged. Missing, unknown,
 * and revoked keys all produce the exact same generic {@code 401} RFC 7807 response.</p>
 */
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String API_KEY_HEADER = "X-API-Key";

    private static final String PROXY_PATH_PREFIX = "/api/v1/proxy";
    private static final String UNAUTHORIZED_DETAIL = "Missing or invalid API key";

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyHasher apiKeyHasher;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthenticationFilter(ApiKeyRepository apiKeyRepository,
                                      ApiKeyHasher apiKeyHasher,
                                      ObjectMapper objectMapper) {
        this.apiKeyRepository = apiKeyRepository;
        this.apiKeyHasher = apiKeyHasher;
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
        String rawApiKey = request.getHeader(API_KEY_HEADER);
        if (rawApiKey == null || rawApiKey.isBlank()) {
            writeUnauthorized(response);
            return;
        }

        String keyHash = apiKeyHasher.sha256Hex(rawApiKey);
        Optional<ApiKey> apiKey = apiKeyRepository.findByKeyHashAndActiveTrue(keyHash);
        if (apiKey.isEmpty()) {
            writeUnauthorized(response);
            return;
        }

        Department department = apiKey.get().getDepartment();
        AuthenticatedDepartment principal = new AuthenticatedDepartment(
                department.getId(),
                apiKey.get().getId(),
                department.getName(),
                department.getRpmLimit()
        );

        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthenticationToken(principal));
        filterChain.doFilter(request, response);
    }

    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, UNAUTHORIZED_DETAIL);
        problemDetail.setTitle("Unauthorized");

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), problemDetail);
    }
}
