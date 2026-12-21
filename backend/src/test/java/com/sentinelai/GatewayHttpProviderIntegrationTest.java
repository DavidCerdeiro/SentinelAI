package com.sentinelai;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.sentinelai.dto.GatewayRequest;
import com.sentinelai.dto.GatewayResponse;
import com.sentinelai.entity.AiModel;
import com.sentinelai.entity.ApiKey;
import com.sentinelai.entity.Department;
import com.sentinelai.repository.AiModelRepository;
import com.sentinelai.repository.ApiKeyRepository;
import com.sentinelai.repository.DepartmentRepository;
import com.sentinelai.security.ApiKeyHasher;
import com.sentinelai.security.RateLimiterService;
import com.sentinelai.service.CostService;
import com.sentinelai.service.budget.QuotaStatus;
import com.sentinelai.service.pii.MaskedPrompt;
import com.sentinelai.service.pii.PiiMaskingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end integration tests for the real {@code HttpAiClient} wired through the gateway against
 * WireMock and Flyway-migrated PostgreSQL 16.
 *
 * <p>These tests exercise the complete pipeline — authentication, PII masking, pessimistic budget
 * reservation, real outbound HTTP call, exact cost settlement and receipt persistence — and verify
 * that a failed or timed-out upstream call releases its reservation without touching
 * {@code departments.current_spend} or inserting a receipt.</p>
 *
 * <p>WireMock runs on a dynamic port with plaintext HTTP/2 disabled: the JDK {@link java.net.http.HttpClient}
 * used by {@code HttpAiClient} otherwise attempts an h2c upgrade that Jetty rejects with RST_STREAM.</p>
 */
class GatewayHttpProviderIntegrationTest extends AbstractIntegrationTest {

    private static final String COMPLETIONS_PATH = "/v1/chat/completions";
    private static final String PROXY_PATH = "/api/v1/proxy/completions";
    private static final String API_KEY_HEADER = "X-API-Key";
    private static final String QUOTA_STATUS_HEADER = "X-Sentinel-Quota-Status";
    private static final String UPSTREAM_API_KEY = "test-upstream-key";
    private static final String UPSTREAM_SECRET_MARKER = "upstream-internal-secret-body";

    private static final String RAW_DNI = "12345678Z";
    private static final String RAW_IBAN = "ES9121000418450200051332";
    private static final String RAW_EMAIL = "alice@example.com";
    private static final String RAW_PHONE = "612345678";
    private static final String RAW_PROMPT = "Please review account " + RAW_IBAN + " for DNI " + RAW_DNI
            + ", email " + RAW_EMAIL + ", phone " + RAW_PHONE + ".";
    private static final Map<String, Integer> EXPECTED_SUMMARY = Map.of(
            "IBAN", 1, "DNI", 1, "EMAIL", 1, "PHONE", 1);

    private static final int PROMPT_TOKENS = 42;
    private static final int COMPLETION_TOKENS = 17;
    private static final int OVERRUN_COMPLETION_TOKENS = 1000;
    private static final BigDecimal INITIAL_SPEND = new BigDecimal("1.000000");
    private static final BigDecimal MONTHLY_BUDGET = new BigDecimal("100.000000");

    @RegisterExtension
    static final WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig()
                    .dynamicPort()
                    .http2PlainDisabled(true))
            .build();

    @DynamicPropertySource
    static void configureHttpProvider(DynamicPropertyRegistry registry) {
        registry.add("sentinelai.ai.provider", () -> "http");
        registry.add("sentinelai.ai.base-url", () -> wireMock.getRuntimeInfo().getHttpBaseUrl());
        registry.add("sentinelai.ai.api-key", () -> UPSTREAM_API_KEY);
        registry.add("sentinelai.ai.connect-timeout", () -> "2s");
        registry.add("sentinelai.ai.read-timeout", () -> "400ms");
    }

    private final TestRestTemplate restTemplate;
    private final JdbcTemplate jdbcTemplate;
    private final DepartmentRepository departmentRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final AiModelRepository aiModelRepository;
    private final ApiKeyHasher apiKeyHasher;
    private final RateLimiterService rateLimiterService;
    private final CostService costService;
    private final PiiMaskingService piiMaskingService;

    @Autowired
    GatewayHttpProviderIntegrationTest(TestRestTemplate restTemplate,
                                       JdbcTemplate jdbcTemplate,
                                       DepartmentRepository departmentRepository,
                                       ApiKeyRepository apiKeyRepository,
                                       AiModelRepository aiModelRepository,
                                       ApiKeyHasher apiKeyHasher,
                                       RateLimiterService rateLimiterService,
                                       CostService costService,
                                       PiiMaskingService piiMaskingService) {
        this.restTemplate = restTemplate;
        this.jdbcTemplate = jdbcTemplate;
        this.departmentRepository = departmentRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.aiModelRepository = aiModelRepository;
        this.apiKeyHasher = apiKeyHasher;
        this.rateLimiterService = rateLimiterService;
        this.costService = costService;
        this.piiMaskingService = piiMaskingService;
    }

    @BeforeEach
    void cleanState() {
        wireMock.resetAll();
        jdbcTemplate.execute("DELETE FROM usage_receipts");
        jdbcTemplate.execute("DELETE FROM api_keys");
        jdbcTemplate.execute("DELETE FROM ai_models");
        jdbcTemplate.execute("DELETE FROM departments");
        rateLimiterService.reset();
    }

    // ---------------------------------------------------------------------
    // Happy path through the real HTTP client
    // ---------------------------------------------------------------------

    @Test
    void httpProviderHappyPathPersistsMaskedReceiptAndExactSettledSpend() {
        Department department = seedDepartment("HTTP Happy Path", BigDecimal.ZERO);
        String apiKey = seedApiKey(department);
        AiModel model = seedModel("it-http-" + UUID.randomUUID());
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(okJson(validCompletion(model.getModelCode()))));

        ResponseEntity<GatewayResponse> response = postCompletion(apiKey, model.getModelCode(), RAW_PROMPT);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("NORMAL", response.getHeaders().getFirst(QUOTA_STATUS_HEADER));
        GatewayResponse body = response.getBody();
        assertNotNull(body);
        assertEquals("Masked account summary is ready.", body.answer());
        assertEquals(PROMPT_TOKENS, body.inputTokens());
        assertEquals(COMPLETION_TOKENS, body.outputTokens());
        assertEquals(EXPECTED_SUMMARY, body.redactedEntitiesSummary());
        assertTrue(body.maskedPrompt().contains("[DNI_1]"));
        assertTrue(body.maskedPrompt().contains("[IBAN_1]"));
        assertTrue(body.maskedPrompt().contains("[EMAIL_1]"));
        assertTrue(body.maskedPrompt().contains("[PHONE_1]"));
        assertEquals(QuotaStatus.NORMAL, body.quota().status());

        BigDecimal expectedCost = costService.calculateExactCost(model, PROMPT_TOKENS, COMPLETION_TOKENS);
        assertEquals(0, expectedCost.compareTo(body.cost()));
        assertEquals(6, body.cost().scale());

        // WireMock must have received only masked content, never the raw PII.
        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo(COMPLETIONS_PATH)));
        assertEquals(1, requests.size());
        String upstreamBody = requests.get(0).getBodyAsString();
        for (String placeholder : List.of("[DNI_1]", "[IBAN_1]", "[EMAIL_1]", "[PHONE_1]")) {
            assertTrue(upstreamBody.contains(placeholder), "upstream body must contain " + placeholder);
        }
        assertNoRawPii(upstreamBody);

        // PostgreSQL holds the masked prompt and the exact reconciled cost.
        String storedMaskedPrompt = jdbcTemplate.queryForObject(
                "SELECT masked_prompt FROM usage_receipts WHERE id = ?",
                String.class, body.receiptId());
        assertNotNull(storedMaskedPrompt);
        assertEquals(body.maskedPrompt(), storedMaskedPrompt);
        assertNoRawPii(storedMaskedPrompt);

        BigDecimal storedCost = jdbcTemplate.queryForObject(
                "SELECT total_cost FROM usage_receipts WHERE id = ?",
                BigDecimal.class, body.receiptId());
        assertNotNull(storedCost);
        assertEquals(0, expectedCost.compareTo(storedCost));
        assertEquals(0, readSpend(department.getId()).compareTo(expectedCost));
    }

    // ---------------------------------------------------------------------
    // Upstream 500 rollback
    // ---------------------------------------------------------------------

    @Test
    void upstreamHttp500RollsBackReservationWithoutLeakingSecret() {
        Department department = seedDepartment("HTTP 500 Rollback", INITIAL_SPEND);
        String apiKey = seedApiKey(department);
        AiModel model = seedModel("it-http-500-" + UUID.randomUUID());
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"message\":\"" + UPSTREAM_SECRET_MARKER + "\"}}")));

        ResponseEntity<String> response = postCompletionRaw(apiKey, model.getModelCode(), RAW_PROMPT);

        assertEquals(502, response.getStatusCode().value());
        assertProblemJson(response, 502);
        assertNotNull(response.getBody());
        assertFalse(response.getBody().contains(UPSTREAM_SECRET_MARKER),
                "upstream secret body must not leak into the ProblemDetail");
        assertFalse(response.getBody().contains(UPSTREAM_API_KEY),
                "upstream API key must not leak into the ProblemDetail");

        assertEquals(0, readSpend(department.getId()).compareTo(INITIAL_SPEND),
                "the reservation must be released on upstream failure");
        assertEquals(0, receiptCount(department.getId()),
                "a failed upstream call must not create a usage receipt");

        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo(COMPLETIONS_PATH)));
        assertEquals(1, requests.size());
        assertNoRawPii(requests.get(0).getBodyAsString());
    }

    // ---------------------------------------------------------------------
    // Upstream read timeout rollback
    // ---------------------------------------------------------------------

    @Test
    void upstreamReadTimeoutRollsBackReservationAndPersistsNoReceipt() {
        Department department = seedDepartment("HTTP Timeout Rollback", INITIAL_SPEND);
        String apiKey = seedApiKey(department);
        AiModel model = seedModel("it-http-timeout-" + UUID.randomUUID());
        // 1500ms delay exceeds the 400ms read timeout configured via @DynamicPropertySource.
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(okJson(validCompletion(model.getModelCode())).withFixedDelay(1500)));

        ResponseEntity<String> response = postCompletionRaw(apiKey, model.getModelCode(), RAW_PROMPT);

        assertEquals(504, response.getStatusCode().value());
        assertProblemJson(response, 504);
        assertNotNull(response.getBody());
        assertFalse(response.getBody().contains(UPSTREAM_SECRET_MARKER));

        assertEquals(0, readSpend(department.getId()).compareTo(INITIAL_SPEND),
                "the reservation must be released on an upstream timeout");
        assertEquals(0, receiptCount(department.getId()),
                "a timed-out upstream call must not create a usage receipt");

        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo(COMPLETIONS_PATH)));
        assertEquals(1, requests.size());
        assertNoRawPii(requests.get(0).getBodyAsString());
    }

    // ---------------------------------------------------------------------
    // Over-budget settlement
    // ---------------------------------------------------------------------

    @Test
    void overBudgetSettlementBillsExactCostAndBlocksSubsequentRequests() {
        AiModel model = seedModel("it-http-overrun-" + UUID.randomUUID());
        MaskedPrompt maskedPrompt = piiMaskingService.mask(RAW_PROMPT);
        BigDecimal reservedAmount = costService.estimateReservationCost(model, maskedPrompt);
        BigDecimal exactCost = costService.calculateExactCost(
                model, PROMPT_TOKENS, OVERRUN_COMPLETION_TOKENS);
        assertTrue(exactCost.compareTo(reservedAmount) > 0,
                "fixture must bill more than the 512-token reservation");

        Department department = seedDepartmentWithBudget("HTTP Overrun", reservedAmount);
        String apiKey = seedApiKey(department);
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(okJson(validCompletion(
                        model.getModelCode(), OVERRUN_COMPLETION_TOKENS))));

        ResponseEntity<GatewayResponse> response = postCompletion(
                apiKey, model.getModelCode(), RAW_PROMPT);

        assertEquals(200, response.getStatusCode().value(),
                "settlement must succeed and bill the exact over-budget cost");
        assertEquals("EXCEEDED", response.getHeaders().getFirst(QUOTA_STATUS_HEADER));
        GatewayResponse body = response.getBody();
        assertNotNull(body);
        assertEquals(QuotaStatus.EXCEEDED, body.quota().status());
        assertEquals(0, body.quota().remainingBudget().compareTo(BigDecimal.ZERO));
        assertEquals(6, body.quota().remainingBudget().scale());
        assertTrue(body.quota().warningActive());
        assertEquals(0, body.quota().currentSpent().compareTo(exactCost));
        assertEquals(0, body.cost().compareTo(exactCost));

        // PostgreSQL records the exact billed spend and the usage receipt.
        BigDecimal storedSpend = readSpend(department.getId());
        assertEquals(0, storedSpend.compareTo(exactCost));
        assertTrue(storedSpend.compareTo(reservedAmount) > 0,
                "settled spend must exceed the original reservation");
        assertEquals(1, receiptCount(department.getId()));
        BigDecimal storedCost = jdbcTemplate.queryForObject(
                "SELECT total_cost FROM usage_receipts WHERE id = ?",
                BigDecimal.class,
                body.receiptId());
        assertNotNull(storedCost);
        assertEquals(0, storedCost.compareTo(exactCost));

        // The next request for the same department is blocked before the provider call.
        ResponseEntity<String> blocked = postCompletionRaw(apiKey, model.getModelCode(), RAW_PROMPT);
        assertEquals(402, blocked.getStatusCode().value());
        assertProblemJson(blocked, 402);
        assertNotNull(blocked.getBody());
        assertTrue(blocked.getBody().contains("\"quotaStatus\":\"EXCEEDED\""));
        assertEquals(0, readSpend(department.getId()).compareTo(exactCost),
                "a blocked request must not modify settled spend");
        assertEquals(1, receiptCount(department.getId()));
        assertEquals(1, wireMock.findAll(postRequestedFor(urlEqualTo(COMPLETIONS_PATH))).size(),
                "the blocked request must never reach the AI provider");
    }

    // ---------------------------------------------------------------------
    // Fixtures and helpers
    // ---------------------------------------------------------------------

    private Department seedDepartment(String label, BigDecimal initialSpend) {
        Department department = new Department(
                label + " " + UUID.randomUUID(),
                MONTHLY_BUDGET,
                (short) 80,
                100
        );
        department.setCurrentSpend(initialSpend);
        return departmentRepository.saveAndFlush(department);
    }

    private Department seedDepartmentWithBudget(String label, BigDecimal monthlyBudget) {
        return departmentRepository.saveAndFlush(new Department(
                label + " " + UUID.randomUUID(),
                monthlyBudget,
                (short) 80,
                100
        ));
    }

    private String seedApiKey(Department department) {
        String rawKey = "sai-http-it-" + UUID.randomUUID();
        apiKeyRepository.saveAndFlush(new ApiKey(
                department,
                apiKeyHasher.sha256Hex(rawKey),
                "sai-http-it",
                "GatewayHttpProviderIntegrationTest"
        ));
        return rawKey;
    }

    private AiModel seedModel(String code) {
        return aiModelRepository.saveAndFlush(new AiModel(
                code,
                "openai",
                new BigDecimal("0.150000"),
                new BigDecimal("0.600000")
        ));
    }

    private ResponseEntity<GatewayResponse> postCompletion(String apiKey, String modelCode, String prompt) {
        return restTemplate.exchange(
                PROXY_PATH,
                HttpMethod.POST,
                new HttpEntity<>(new GatewayRequest(modelCode, prompt), headers(apiKey)),
                GatewayResponse.class
        );
    }

    private ResponseEntity<String> postCompletionRaw(String apiKey, String modelCode, String prompt) {
        return restTemplate.exchange(
                PROXY_PATH,
                HttpMethod.POST,
                new HttpEntity<>(new GatewayRequest(modelCode, prompt), headers(apiKey)),
                String.class
        );
    }

    private static HttpHeaders headers(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(API_KEY_HEADER, apiKey);
        return headers;
    }

    private BigDecimal readSpend(UUID departmentId) {
        BigDecimal spend = jdbcTemplate.queryForObject(
                "SELECT current_spend FROM departments WHERE id = ?", BigDecimal.class, departmentId);
        assertNotNull(spend);
        return spend;
    }

    private long receiptCount(UUID departmentId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM usage_receipts WHERE department_id = ?", Long.class, departmentId);
        assertNotNull(count);
        return count;
    }

    private static String validCompletion(String modelCode) {
        return validCompletion(modelCode, COMPLETION_TOKENS);
    }

    private static String validCompletion(String modelCode, int completionTokens) {
        return """
                {
                  "id": "chatcmpl-integration-test",
                  "object": "chat.completion",
                  "created": 1735689600,
                  "model": "%s",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "Masked account summary is ready."
                      },
                      "finish_reason": "stop"
                    }
                  ],
                  "usage": {
                    "prompt_tokens": %d,
                    "completion_tokens": %d,
                    "total_tokens": %d
                  }
                }
                """.formatted(
                modelCode,
                PROMPT_TOKENS,
                completionTokens,
                PROMPT_TOKENS + completionTokens);
    }

    private static void assertNoRawPii(String text) {
        for (String rawPii : List.of(RAW_DNI, RAW_IBAN, RAW_EMAIL, RAW_PHONE, "alice")) {
            assertFalse(text.contains(rawPii), "raw PII must never appear: " + rawPii);
        }
    }

    private static void assertProblemJson(ResponseEntity<String> response, int expectedStatus) {
        MediaType contentType = response.getHeaders().getContentType();
        assertNotNull(contentType);
        assertTrue(contentType.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON),
                "expected application/problem+json but was " + contentType);
        assertTrue(response.getBody().contains("\"status\":" + expectedStatus));
    }
}
