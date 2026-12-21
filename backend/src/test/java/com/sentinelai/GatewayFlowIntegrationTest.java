package com.sentinelai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentinelai.client.AiClient;
import com.sentinelai.client.AiCompletionResult;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end integration tests for {@code POST /api/v1/proxy/completions} using the default local
 * {@code mock} AI provider, the full Spring Security chain, Flyway-migrated PostgreSQL 16 and the
 * real {@link GatewayService} pipeline.
 *
 * <p>Tests inspect PostgreSQL directly with {@link JdbcTemplate} so PII persistence, exact monetary
 * settlement and pessimistic-lock budget concurrency are validated at the storage boundary, not
 * through mocks.</p>
 *
 * <p>Every test seeds its own uniquely named department/model and clears the four business tables
 * in {@link #cleanState()}, so execution order relative to the other {@code *IntegrationTest}
 * classes (which also clear state) is irrelevant.</p>
 */
class GatewayFlowIntegrationTest extends AbstractIntegrationTest {

    private static final String COMPLETIONS_PATH = "/api/v1/proxy/completions";
    private static final String API_KEY_HEADER = "X-API-Key";
    private static final String QUOTA_STATUS_HEADER = "X-Sentinel-Quota-Status";

    private static final String RAW_DNI = "12345678Z";
    private static final String RAW_IBAN = "ES9121000418450200051332";
    private static final String RAW_EMAIL = "alice@example.com";
    private static final String RAW_PHONE = "612345678";

    private static final String RAW_PROMPT = "Please review account " + RAW_IBAN + " for DNI " + RAW_DNI
            + ", email " + RAW_EMAIL + ", phone " + RAW_PHONE + ".";
    private static final String EXPECTED_MASKED_PROMPT = "Please review account [IBAN_1] for DNI [DNI_1]"
            + ", email [EMAIL_1], phone [PHONE_1].";
    private static final Map<String, Integer> EXPECTED_SUMMARY = Map.of(
            "IBAN", 1, "DNI", 1, "EMAIL", 1, "PHONE", 1);

    /**
     * A one-token input tariff with a negligible output tariff makes the conservative reservation
     * (which assumes 512 output tokens) equal to the exact settled cost. This lets the quota and
     * concurrency tests derive deterministic budgets from {@link CostService} instead of hard-coded
     * magic numbers.
     */
    private static final BigDecimal MODEL_INPUT_COST = new BigDecimal("1000000.000000");
    private static final BigDecimal MODEL_OUTPUT_COST = new BigDecimal("0.000001");

    private final TestRestTemplate restTemplate;
    private final JdbcTemplate jdbcTemplate;
    private final DepartmentRepository departmentRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final AiModelRepository aiModelRepository;
    private final ApiKeyHasher apiKeyHasher;
    private final RateLimiterService rateLimiterService;
    private final PiiMaskingService piiMaskingService;
    private final CostService costService;
    private final AiClient aiClient;
    private final ObjectMapper objectMapper;

    @Autowired
    GatewayFlowIntegrationTest(TestRestTemplate restTemplate,
                               JdbcTemplate jdbcTemplate,
                               DepartmentRepository departmentRepository,
                               ApiKeyRepository apiKeyRepository,
                               AiModelRepository aiModelRepository,
                               ApiKeyHasher apiKeyHasher,
                               RateLimiterService rateLimiterService,
                               PiiMaskingService piiMaskingService,
                               CostService costService,
                               AiClient aiClient,
                               ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.jdbcTemplate = jdbcTemplate;
        this.departmentRepository = departmentRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.aiModelRepository = aiModelRepository;
        this.apiKeyHasher = apiKeyHasher;
        this.rateLimiterService = rateLimiterService;
        this.piiMaskingService = piiMaskingService;
        this.costService = costService;
        this.aiClient = aiClient;
        this.objectMapper = objectMapper;
    }

    @BeforeEach
    void cleanState() {
        jdbcTemplate.execute("DELETE FROM usage_receipts");
        jdbcTemplate.execute("DELETE FROM api_keys");
        jdbcTemplate.execute("DELETE FROM ai_models");
        jdbcTemplate.execute("DELETE FROM departments");
        rateLimiterService.reset();
    }

    // ---------------------------------------------------------------------
    // Happy path / PII persistence
    // ---------------------------------------------------------------------

    @Test
    void happyPathMasksAllPiiAndPersistsNoRawPii() throws Exception {
        Department department = seedDepartment("PII Flow", new BigDecimal("1000.000000"));
        String apiKey = seedApiKey(department);
        AiModel model = seedModel("it-pii-" + UUID.randomUUID(),
                new BigDecimal("0.150000"), new BigDecimal("0.600000"));

        ResponseEntity<GatewayResponse> response = postCompletion(apiKey, model.getModelCode(), RAW_PROMPT);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("NORMAL", response.getHeaders().getFirst(QUOTA_STATUS_HEADER));
        GatewayResponse body = response.getBody();
        assertNotNull(body);
        assertEquals(EXPECTED_MASKED_PROMPT, body.maskedPrompt());
        assertEquals(EXPECTED_SUMMARY, body.redactedEntitiesSummary());
        assertNotNull(body.answer());
        assertFalse(body.answer().isBlank());
        assertTrue(body.inputTokens() > 0);
        assertTrue(body.outputTokens() > 0);
        assertNotNull(body.cost());
        assertTrue(body.cost().signum() > 0);
        assertEquals(6, body.cost().scale());
        assertNotNull(body.quota());
        assertEquals(QuotaStatus.NORMAL, body.quota().status());
        assertFalse(body.quota().warningActive());
        assertNotNull(body.receiptId());

        // Direct PostgreSQL read: no raw PII anywhere in the persisted row.
        PersistedReceipt persisted = readReceipt(body.receiptId());
        for (String rawPii : List.of(RAW_DNI, RAW_IBAN, RAW_EMAIL, RAW_PHONE)) {
            assertFalse(persisted.maskedPrompt().contains(rawPii),
                    "raw PII must not be persisted in masked_prompt: " + rawPii);
            assertFalse(persisted.summaryJson().contains(rawPii),
                    "raw PII must not be persisted in the JSONB summary: " + rawPii);
            assertFalse(persisted.rowJson().contains(rawPii),
                    "raw PII must not appear anywhere in the receipt row: " + rawPii);
        }
        assertTrue(persisted.maskedPrompt().contains("[DNI_1]"));
        assertTrue(persisted.maskedPrompt().contains("[IBAN_1]"));
        assertTrue(persisted.maskedPrompt().contains("[EMAIL_1]"));
        assertTrue(persisted.maskedPrompt().contains("[PHONE_1]"));

        Map<String, Integer> storedSummary = objectMapper.readValue(
                persisted.summaryJson(), new TypeReference<Map<String, Integer>>() {
                });
        assertEquals(EXPECTED_SUMMARY, storedSummary);
        assertEquals(0, persisted.totalCost().compareTo(body.cost()));
        assertEquals(6, persisted.totalCost().scale());

        BigDecimal storedSpend = readSpend(department.getId());
        assertEquals(0, storedSpend.compareTo(body.cost()));
    }

    // ---------------------------------------------------------------------
    // Validation / model resolution error safety
    // ---------------------------------------------------------------------

    @Test
    void unknownAndInactiveModelsReturn404WithoutSpendOrReceipts() {
        Department department = seedDepartment("Model Errors", new BigDecimal("100.000000"));
        department.setCurrentSpend(new BigDecimal("1.000000"));
        departmentRepository.saveAndFlush(department);
        String apiKey = seedApiKey(department);

        AiModel inactive = seedModel("it-inactive-" + UUID.randomUUID(),
                MODEL_INPUT_COST, MODEL_OUTPUT_COST);
        inactive.setActive(false);
        aiModelRepository.saveAndFlush(inactive);

        for (String modelCode : List.of("no-such-model-" + UUID.randomUUID(), inactive.getModelCode())) {
            ResponseEntity<String> response = postCompletionRaw(apiKey, modelCode, RAW_PROMPT);

            assertEquals(404, response.getStatusCode().value());
            assertProblemJson(response, 404);
            assertFalse(response.getBody().contains(RAW_DNI));
            assertFalse(response.getBody().contains(RAW_EMAIL));
        }

        assertEquals(0, receiptCount(department.getId()));
        assertEquals(0, readSpend(department.getId()).compareTo(new BigDecimal("1.000000")));
    }

    @Test
    void invalidRequestsReturn400ProblemDetailWithoutLeakingRejectedValues() {
        Department department = seedDepartment("Validation", new BigDecimal("100.000000"));
        String apiKey = seedApiKey(department);
        AiModel model = seedModel("it-validation-" + UUID.randomUUID(),
                MODEL_INPUT_COST, MODEL_OUTPUT_COST);

        List<GatewayRequest> invalidRequests = List.of(
                new GatewayRequest("", RAW_PROMPT),
                new GatewayRequest(model.getModelCode(), "   "),
                new GatewayRequest(model.getModelCode(), "x".repeat(32_000) + RAW_EMAIL)
        );

        for (GatewayRequest invalid : invalidRequests) {
            HttpHeaders headers = new HttpHeaders();
            headers.set(API_KEY_HEADER, apiKey);
            ResponseEntity<String> response = restTemplate.exchange(
                    COMPLETIONS_PATH, HttpMethod.POST, new HttpEntity<>(invalid, headers), String.class);

            assertEquals(400, response.getStatusCode().value());
            assertProblemJson(response, 400);
            assertNotNull(response.getBody());
            assertTrue(response.getBody().contains("\"errors\""));
            for (String rawPii : List.of(RAW_DNI, RAW_IBAN, RAW_EMAIL, RAW_PHONE)) {
                assertFalse(response.getBody().contains(rawPii),
                        "validation errors must not leak rejected prompt values: " + rawPii);
            }
        }

        assertEquals(0, receiptCount(department.getId()));
        assertEquals(0, readSpend(department.getId()).compareTo(BigDecimal.ZERO));
    }

    // ---------------------------------------------------------------------
    // Quota transitions
    // ---------------------------------------------------------------------

    @Test
    void quotaTransitionsFromNormalToWarningToExceeded() {
        AiModel model = seedModel("it-quota-" + UUID.randomUUID(), MODEL_INPUT_COST, MODEL_OUTPUT_COST);
        BigDecimal perRequestCost = exactCostFor(model);
        // 2 x cost == 80% of budget; a third reservation can no longer be accommodated.
        BigDecimal monthlyBudget = perRequestCost.multiply(new BigDecimal("2.5"))
                .setScale(6, RoundingMode.DOWN);
        Department department = seedDepartment("Quota", monthlyBudget, (short) 80);
        String apiKey = seedApiKey(department);

        ResponseEntity<GatewayResponse> normal = postCompletion(apiKey, model.getModelCode(), RAW_PROMPT);
        assertEquals(200, normal.getStatusCode().value());
        assertEquals("NORMAL", normal.getHeaders().getFirst(QUOTA_STATUS_HEADER));
        GatewayResponse normalBody = normal.getBody();
        assertNotNull(normalBody);
        assertEquals(QuotaStatus.NORMAL, normalBody.quota().status());
        assertFalse(normalBody.quota().warningActive());
        assertTrue(normalBody.quota().usagePercentage().compareTo(new BigDecimal("80")) < 0);

        ResponseEntity<GatewayResponse> warning = postCompletion(apiKey, model.getModelCode(), RAW_PROMPT);
        assertEquals(200, warning.getStatusCode().value());
        assertEquals("WARNING", warning.getHeaders().getFirst(QUOTA_STATUS_HEADER));
        GatewayResponse warningBody = warning.getBody();
        assertNotNull(warningBody);
        assertEquals(QuotaStatus.WARNING, warningBody.quota().status());
        assertTrue(warningBody.quota().warningActive());
        assertTrue(warningBody.quota().usagePercentage().compareTo(new BigDecimal("80")) >= 0);
        assertTrue(warningBody.quota().usagePercentage().compareTo(new BigDecimal("100")) < 0);

        BigDecimal spendAfterTwo = readSpend(department.getId());
        assertEquals(0, spendAfterTwo.compareTo(perRequestCost.multiply(BigDecimal.valueOf(2))));

        ResponseEntity<String> exceeded = postCompletionRaw(apiKey, model.getModelCode(), RAW_PROMPT);
        assertEquals(402, exceeded.getStatusCode().value());
        assertProblemJson(exceeded, 402);
        assertNotNull(exceeded.getBody());
        assertTrue(exceeded.getBody().contains("\"quotaStatus\":\"EXCEEDED\""));
        assertEquals(0, readSpend(department.getId()).compareTo(spendAfterTwo));
        assertEquals(2, receiptCount(department.getId()));
    }

    // ---------------------------------------------------------------------
    // Multi-threaded budget concurrency
    // ---------------------------------------------------------------------

    @Test
    void concurrentRequestsNeverOverspendAndKeepReceiptsInSync() throws Exception {
        AiModel model = seedModel("it-concurrent-" + UUID.randomUUID(),
                MODEL_INPUT_COST, MODEL_OUTPUT_COST);
        BigDecimal perRequestCost = exactCostFor(model);
        // Exactly three reservations fit; the remaining five must be rejected with 402.
        BigDecimal monthlyBudget = perRequestCost.multiply(BigDecimal.valueOf(3))
                .setScale(6, RoundingMode.DOWN);
        Department department = seedDepartment("Concurrency", monthlyBudget, (short) 80, 100);
        String apiKey = seedApiKey(department);

        int requestCount = 8;
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        CountDownLatch startBarrier = new CountDownLatch(1);
        List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < requestCount; i++) {
                futures.add(executor.submit(() -> {
                    startBarrier.await();
                    return postCompletionRaw(apiKey, model.getModelCode(), RAW_PROMPT);
                }));
            }
            startBarrier.countDown();

            List<ResponseEntity<String>> responses = new ArrayList<>();
            for (Future<ResponseEntity<String>> future : futures) {
                responses.add(future.get(60, TimeUnit.SECONDS));
            }

            long accepted = responses.stream().filter(r -> r.getStatusCode().value() == 200).count();
            long blocked = responses.stream().filter(r -> r.getStatusCode().value() == 402).count();
            assertEquals(requestCount, accepted + blocked,
                    "every request must be either 200 or 402 (no 500, no 429)");
            assertTrue(accepted >= 1, "at least one request must succeed");
            assertTrue(blocked >= 1, "at least one request must be blocked by the budget");
            responses.stream()
                    .filter(r -> r.getStatusCode().value() == 200)
                    .forEach(r -> assertNotNull(r.getHeaders().getFirst(QUOTA_STATUS_HEADER),
                            "successful responses must carry the quota status header"));

            BigDecimal currentSpend = readSpend(department.getId());
            BigDecimal summedReceipts = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(total_cost), 0) FROM usage_receipts WHERE department_id = ?",
                    BigDecimal.class, department.getId());
            assertNotNull(summedReceipts);
            Long receipts = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM usage_receipts WHERE department_id = ?",
                    Long.class, department.getId());
            assertNotNull(receipts);

            assertTrue(currentSpend.compareTo(monthlyBudget) <= 0,
                    "pessimistic locking must keep spend within the monthly budget");
            assertEquals(0, currentSpend.compareTo(summedReceipts),
                    "current_spend must equal the exact SUM of persisted receipt costs");
            assertEquals(accepted, receipts.longValue(),
                    "receipt count must equal the number of 200 OK responses");
        } finally {
            executor.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------
    // Fixtures and helpers
    // ---------------------------------------------------------------------

    private Department seedDepartment(String label, BigDecimal monthlyBudget) {
        return seedDepartment(label, monthlyBudget, (short) 80, 100);
    }

    private Department seedDepartment(String label, BigDecimal monthlyBudget, short thresholdPct) {
        return seedDepartment(label, monthlyBudget, thresholdPct, 100);
    }

    private Department seedDepartment(String label, BigDecimal monthlyBudget, short thresholdPct, int rpmLimit) {
        return departmentRepository.saveAndFlush(new Department(
                label + " " + UUID.randomUUID(),
                monthlyBudget.setScale(6, RoundingMode.HALF_UP),
                thresholdPct,
                rpmLimit
        ));
    }

    private String seedApiKey(Department department) {
        String rawKey = "sai-it-" + UUID.randomUUID();
        apiKeyRepository.saveAndFlush(new ApiKey(
                department,
                apiKeyHasher.sha256Hex(rawKey),
                "sai-it-test",
                "GatewayFlowIntegrationTest"
        ));
        return rawKey;
    }

    private AiModel seedModel(String code, BigDecimal inputCost, BigDecimal outputCost) {
        return aiModelRepository.saveAndFlush(new AiModel(code, "test", inputCost, outputCost));
    }

    private BigDecimal exactCostFor(AiModel model) {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(RAW_PROMPT);
        AiCompletionResult completion = aiClient.complete(maskedPrompt, model);
        return costService.calculateExactCost(model, completion.inputTokens(), completion.outputTokens());
    }

    private ResponseEntity<GatewayResponse> postCompletion(String apiKey, String modelCode, String prompt) {
        return restTemplate.exchange(
                COMPLETIONS_PATH,
                HttpMethod.POST,
                new HttpEntity<>(new GatewayRequest(modelCode, prompt), headers(apiKey)),
                GatewayResponse.class
        );
    }

    private ResponseEntity<String> postCompletionRaw(String apiKey, String modelCode, String prompt) {
        return restTemplate.exchange(
                COMPLETIONS_PATH,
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

    private PersistedReceipt readReceipt(UUID receiptId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT masked_prompt,
                       redacted_entities_summary::text AS summary_json,
                       total_cost,
                       row_to_json(ur)::text AS row_json
                FROM usage_receipts ur
                WHERE id = ?
                """,
                (rs, rowNum) -> new PersistedReceipt(
                        rs.getString("masked_prompt"),
                        rs.getString("summary_json"),
                        rs.getBigDecimal("total_cost"),
                        rs.getString("row_json")),
                receiptId);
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

    private static void assertProblemJson(ResponseEntity<String> response, int expectedStatus) {
        MediaType contentType = response.getHeaders().getContentType();
        assertNotNull(contentType);
        assertTrue(contentType.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON),
                "expected application/problem+json but was " + contentType);
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("\"status\":" + expectedStatus));
    }

    private record PersistedReceipt(String maskedPrompt,
                                    String summaryJson,
                                    BigDecimal totalCost,
                                    String rowJson) {
    }
}
