package com.sentinelai;

import com.sentinelai.entity.AiModel;
import com.sentinelai.entity.ApiKey;
import com.sentinelai.entity.Department;
import com.sentinelai.entity.UsageReceipt;
import com.sentinelai.repository.AiModelRepository;
import com.sentinelai.repository.ApiKeyRepository;
import com.sentinelai.repository.DepartmentRepository;
import com.sentinelai.repository.UsageReceiptRepository;
import com.sentinelai.service.pii.MaskedPrompt;
import com.sentinelai.service.pii.PiiMaskingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Integration tests covering Flyway migrations, database CHECK constraints and entity mapping
 * against a real PostgreSQL instance.
 */
class DatabaseMigrationIntegrationTest extends AbstractIntegrationTest {

    private static final String DEPARTMENT_NAME = "Engineering";
    private static final String API_KEY_HASH = "0123456789abcdef".repeat(4);

    private final JdbcTemplate jdbcTemplate;
    private final DepartmentRepository departmentRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final AiModelRepository aiModelRepository;
    private final UsageReceiptRepository usageReceiptRepository;
    private final PiiMaskingService piiMaskingService;

    @Autowired
    DatabaseMigrationIntegrationTest(
            JdbcTemplate jdbcTemplate,
            DepartmentRepository departmentRepository,
            ApiKeyRepository apiKeyRepository,
            AiModelRepository aiModelRepository,
            UsageReceiptRepository usageReceiptRepository,
            PiiMaskingService piiMaskingService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.departmentRepository = departmentRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.aiModelRepository = aiModelRepository;
        this.usageReceiptRepository = usageReceiptRepository;
        this.piiMaskingService = piiMaskingService;
    }

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM usage_receipts");
        jdbcTemplate.execute("DELETE FROM api_keys");
        jdbcTemplate.execute("DELETE FROM ai_models");
        jdbcTemplate.execute("DELETE FROM departments");
    }

    @Test
    void flywayMigrationCreatesSchemaAndHistory() {
        Integer appliedVersionOne = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = true",
                Integer.class
        );
        assertEquals(1, appliedVersionOne);

        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = 'public' "
                        + "AND table_name IN ('departments', 'api_keys', 'ai_models', 'usage_receipts')",
                String.class
        );
        assertEquals(Set.of("departments", "api_keys", "ai_models", "usage_receipts"), Set.copyOf(tables));
    }

    @Test
    void databaseRejectsDepartmentViolatingCheckConstraints() {
        Department negativeBudget = new Department(
                "Negative Budget",
                new BigDecimal("-1.000000"),
                (short) 80,
                60
        );
        assertThrows(DataIntegrityViolationException.class,
                () -> departmentRepository.saveAndFlush(negativeBudget));

        Department invalidThreshold = new Department(
                "Invalid Threshold",
                new BigDecimal("1000.000000"),
                (short) 150,
                60
        );
        assertThrows(DataIntegrityViolationException.class,
                () -> departmentRepository.saveAndFlush(invalidThreshold));
    }

    @Test
    void usageReceiptRoundTripPreservesPrecisionAndJsonbAndFetchesDepartmentEagerly() {
        Department department = departmentRepository.saveAndFlush(new Department(
                DEPARTMENT_NAME,
                new BigDecimal("1000.000000"),
                (short) 80,
                60
        ));

        ApiKey apiKey = apiKeyRepository.saveAndFlush(new ApiKey(
                department,
                API_KEY_HASH,
                "sk-test-1234",
                "Integration test key"
        ));

        AiModel aiModel = aiModelRepository.saveAndFlush(new AiModel(
                "gpt-4o-mini",
                "openai",
                new BigDecimal("0.150000"),
                new BigDecimal("0.600000")
        ));

        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Contact alice@example.com or bob@example.com with DNI 12345678A"
        );

        UsageReceipt receipt = UsageReceipt.create(
                department,
                apiKey,
                aiModel,
                maskedPrompt,
                10,
                20,
                new BigDecimal("0.000125")
        );
        UsageReceipt saved = usageReceiptRepository.saveAndFlush(receipt);

        UsageReceipt reloaded = usageReceiptRepository.findById(saved.getId()).orElseThrow();
        assertEquals("Contact [EMAIL_1] or [EMAIL_2] with DNI [DNI_1]", reloaded.getMaskedPrompt());
        assertNotNull(reloaded.getTotalCost());
        assertEquals(0, new BigDecimal("0.000125").compareTo(reloaded.getTotalCost()));
        assertEquals(6, reloaded.getTotalCost().scale());

        Map<String, Integer> summary = reloaded.getRedactedEntitiesSummary();
        assertNotNull(summary);
        assertEquals(2, summary.get("EMAIL"));
        assertEquals(1, summary.get("DNI"));

        ApiKey found = apiKeyRepository.findByKeyHashAndActiveTrue(API_KEY_HASH).orElseThrow();
        assertEquals(DEPARTMENT_NAME, found.getDepartment().getName());
    }
}
