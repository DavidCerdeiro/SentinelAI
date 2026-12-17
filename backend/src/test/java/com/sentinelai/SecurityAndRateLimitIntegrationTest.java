package com.sentinelai;

import com.sentinelai.dto.ProxyPingResponse;
import com.sentinelai.entity.ApiKey;
import com.sentinelai.entity.Department;
import com.sentinelai.repository.AiModelRepository;
import com.sentinelai.repository.ApiKeyRepository;
import com.sentinelai.repository.DepartmentRepository;
import com.sentinelai.repository.UsageReceiptRepository;
import com.sentinelai.security.ApiKeyHasher;
import com.sentinelai.security.RateLimiterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end HTTP integration tests for API-key authentication and per-department rate limiting.
 *
 * <p>Uses a real PostgreSQL Testcontainer and the full Spring Security filter chain; no mocks.</p>
 */
class SecurityAndRateLimitIntegrationTest extends AbstractIntegrationTest {

    private static final String PING_PATH = "/api/v1/proxy/ping";
    private static final String API_KEY_HEADER = "X-API-Key";

    private final TestRestTemplate restTemplate;
    private final DepartmentRepository departmentRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final UsageReceiptRepository usageReceiptRepository;
    private final AiModelRepository aiModelRepository;
    private final ApiKeyHasher apiKeyHasher;
    private final RateLimiterService rateLimiterService;

    @Autowired
    SecurityAndRateLimitIntegrationTest(
            TestRestTemplate restTemplate,
            DepartmentRepository departmentRepository,
            ApiKeyRepository apiKeyRepository,
            UsageReceiptRepository usageReceiptRepository,
            AiModelRepository aiModelRepository,
            ApiKeyHasher apiKeyHasher,
            RateLimiterService rateLimiterService
    ) {
        this.restTemplate = restTemplate;
        this.departmentRepository = departmentRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.usageReceiptRepository = usageReceiptRepository;
        this.aiModelRepository = aiModelRepository;
        this.apiKeyHasher = apiKeyHasher;
        this.rateLimiterService = rateLimiterService;
    }

    @BeforeEach
    void cleanState() {
        usageReceiptRepository.deleteAll();
        apiKeyRepository.deleteAll();
        aiModelRepository.deleteAll();
        departmentRepository.deleteAll();
        rateLimiterService.reset();
    }

    @Test
    void missingApiKeyReturns401ProblemDetail() {
        ResponseEntity<String> response = restTemplate.getForEntity(PING_PATH, String.class);

        assertUnauthorizedProblem(response);
    }

    @Test
    void unknownApiKeyReturns401GenericProblemDetail() {
        String unknownKey = "unknown-key-" + UUID.randomUUID();
        ResponseEntity<String> response = getPing(unknownKey);

        assertUnauthorizedProblem(response);
        assertEquals(genericUnauthorizedBody(), response.getBody());
    }

    @Test
    void revokedApiKeyReturnsSameGeneric401AsUnknownKey() {
        Department department = seedDepartment("Revoked Dept", 10);
        String rawKey = "revoked-key-" + UUID.randomUUID();
        seedApiKey(department, rawKey, false);

        ResponseEntity<String> revokedResponse = getPing(rawKey);
        ResponseEntity<String> unknownResponse = getPing("unknown-key-" + UUID.randomUUID());

        assertUnauthorizedProblem(revokedResponse);
        assertUnauthorizedProblem(unknownResponse);
        assertEquals(unknownResponse.getBody(), revokedResponse.getBody());
        assertEquals(genericUnauthorizedBody(), revokedResponse.getBody());
    }

    @Test
    void validApiKeyReturns200WithDepartmentDetailsAndRateLimitHeaders() {
        Department department = seedDepartment("Valid Dept", 5);
        String rawKey = "valid-key-" + UUID.randomUUID();
        seedApiKey(department, rawKey, true);

        ResponseEntity<ProxyPingResponse> response = restTemplate.exchange(
                PING_PATH,
                HttpMethod.GET,
                new HttpEntity<>(apiKeyHeaders(rawKey)),
                ProxyPingResponse.class
        );

        assertEquals(200, response.getStatusCode().value());
        ProxyPingResponse body = response.getBody();
        assertNotNull(body);
        assertEquals(department.getId(), body.departmentId());
        assertEquals("Valid Dept", body.departmentName());
        assertEquals(5, body.rpmLimit());
        assertEquals("5", response.getHeaders().getFirst("X-RateLimit-Limit"));
        assertEquals("4", response.getHeaders().getFirst("X-RateLimit-Remaining"));
    }

    @Test
    void rpmBurstAllowsConfiguredRequestsThenReturns429() {
        Department department = seedDepartment("Burst Dept", 3);
        String rawKey = "burst-key-" + UUID.randomUUID();
        seedApiKey(department, rawKey, true);

        String[] expectedRemaining = {"2", "1", "0"};
        for (String remaining : expectedRemaining) {
            ResponseEntity<String> allowed = getPing(rawKey);
            assertEquals(200, allowed.getStatusCode().value());
            assertEquals("3", allowed.getHeaders().getFirst("X-RateLimit-Limit"));
            assertEquals(remaining, allowed.getHeaders().getFirst("X-RateLimit-Remaining"));
        }

        ResponseEntity<String> rejected = getPing(rawKey);
        assertEquals(429, rejected.getStatusCode().value());
        assertProblemJsonContentType(rejected);
        assertEquals("3", rejected.getHeaders().getFirst("X-RateLimit-Limit"));
        assertEquals("0", rejected.getHeaders().getFirst("X-RateLimit-Remaining"));

        String retryAfter = rejected.getHeaders().getFirst("Retry-After");
        assertNotNull(retryAfter);
        assertTrue(Long.parseLong(retryAfter) >= 1L);
    }

    @Test
    void tenantIsolationKeepsOtherDepartmentOperationalWhenOneIsRateLimited() {
        Department departmentA = seedDepartment("Dept A", 1);
        Department departmentB = seedDepartment("Dept B", 2);
        String rawKeyA = "dept-a-key-" + UUID.randomUUID();
        String rawKeyB = "dept-b-key-" + UUID.randomUUID();
        seedApiKey(departmentA, rawKeyA, true);
        seedApiKey(departmentB, rawKeyB, true);

        ResponseEntity<String> firstA = getPing(rawKeyA);
        assertEquals(200, firstA.getStatusCode().value());
        assertEquals("0", firstA.getHeaders().getFirst("X-RateLimit-Remaining"));

        ResponseEntity<String> secondA = getPing(rawKeyA);
        assertEquals(429, secondA.getStatusCode().value());
        assertProblemJsonContentType(secondA);

        ResponseEntity<String> responseB = getPing(rawKeyB);
        assertEquals(200, responseB.getStatusCode().value());
        assertEquals("2", responseB.getHeaders().getFirst("X-RateLimit-Limit"));
        assertEquals("1", responseB.getHeaders().getFirst("X-RateLimit-Remaining"));
    }

    @Test
    void deniedRouteReturnsProblemDetailJson() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/v1/unknown", String.class);

        assertThat(response.getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().getContentType()).isNotNull();
        assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.getBody()).contains("\"status\":").contains("\"title\":");
    }

    @Test
    void unknownProxyEndpointWithValidKeyReturns404ProblemDetail() {
        Department department = seedDepartment("Valid Dept", 5);
        String rawKey = "valid-key-" + UUID.randomUUID();
        apiKeyRepository.save(new ApiKey(department, apiKeyHasher.sha256Hex(rawKey), "sai_test_val", "test-404"));

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-API-Key", rawKey);

        ResponseEntity<String> response = restTemplate.exchange(
                "/api/v1/proxy/does-not-exist",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getHeaders().getContentType()).isNotNull();
        assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.getBody()).contains("\"status\":404");
    }

    private Department seedDepartment(String name, int rpmLimit) {
        return departmentRepository.saveAndFlush(new Department(
                name,
                new BigDecimal("1000.000000"),
                (short) 80,
                rpmLimit
        ));
    }

    private void seedApiKey(Department department, String rawKey, boolean active) {
        String keyHash = apiKeyHasher.sha256Hex(rawKey);
        ApiKey apiKey = new ApiKey(department, keyHash, "sk-test-1234", "integration-test");
        apiKey.setActive(active);
        apiKeyRepository.saveAndFlush(apiKey);
    }

    private ResponseEntity<String> getPing(String rawKey) {
        return restTemplate.exchange(
                PING_PATH,
                HttpMethod.GET,
                new HttpEntity<>(apiKeyHeaders(rawKey)),
                String.class
        );
    }

    private static HttpHeaders apiKeyHeaders(String rawKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(API_KEY_HEADER, rawKey);
        return headers;
    }

    private static void assertUnauthorizedProblem(ResponseEntity<String> response) {
        assertEquals(401, response.getStatusCode().value());
        assertProblemJsonContentType(response);
    }

    private static void assertProblemJsonContentType(ResponseEntity<?> response) {
        MediaType contentType = response.getHeaders().getContentType();
        assertNotNull(contentType);
        assertTrue(contentType.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON),
                "Expected application/problem+json but was " + contentType);
    }

    private static String genericUnauthorizedBody() {
        return "{\"type\":\"about:blank\",\"title\":\"Unauthorized\","
                + "\"status\":401,\"detail\":\"Missing or invalid API key\"}";
    }
}
