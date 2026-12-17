# AGENTS.md — SentinelAI Engineering Contract

SentinelAI is a monorepo (Spring Boot 3.4 / Java 21 + Angular + PostgreSQL 16 + Docker) that proxies AI requests per department, masks PII before forwarding, enforces RPM limits and monthly budgets, and records usage receipts.

---

## 1. Non-Negotiable Privacy & Security Rules (PII)
- **NEVER** store unmasked prompts in PostgreSQL. NEVER create `raw_prompt` or `original_prompt` columns.
- Both the external AI client and `UsageReceiptRepository` **MUST ONLY** accept prompts already processed by `PiiMaskingService` (enforced at compile time via a dedicated `MaskedPrompt` type).
- **NEVER** enable `CommonsRequestLoggingFilter` with payload logging.
- **NEVER** log HTTP request/response bodies on `/api/v1/proxy/**`.
- **NEVER** print `X-API-Key`, `Authorization` headers, or plaintext API keys in logs, stack traces, or error responses.
- **NEVER** commit real credentials or `.env` files. Use environment variables and `.env.example` only.
- Return RFC 7807 `ProblemDetail` JSON for all `4xx`/`5xx` errors without leaking internal state, rejected field values (`getRejectedValue()`), or raw SQL constraint details.

---

## 2. Architecture & Layer Boundaries (`com.sentinelai`)
Strict technical layering inside `backend/src/main/java/com/sentinelai/`:
- `controller`: HTTP mapping, validation, and DTOs ONLY. **NEVER** inject `*Repository` classes here.
- `service`: Business logic and short `@Transactional` boundaries. **NEVER** hold a DB transaction open across external HTTP calls to AI providers.
- `client`: Outbound HTTP clients for AI providers (real or WireMock-stubbed).
- `repository`: Spring Data JPA interfaces ONLY.
- `entity`: JPA entities. **NEVER** return or accept JPA entities in controllers; map to/from `dto` records inside `service`.
- `security`: SHA-256 `ApiKeyHasher`, authentication filters, and `RateLimiterService`.
- `config` / `exception`: Spring configuration and global `@RestControllerAdvice`.

---

## 3. Backend Standards (Java 21 / Spring Boot 3.4)
- **ALWAYS** use Java `record` for DTOs.
- **ALWAYS** use `BigDecimal` mapped to `NUMERIC(14, 6)` with `RoundingMode.HALF_UP` (scale 6) for all monetary calculations (budgets, spend, token costs). **NEVER** use `double`, `float`, `Double`, or `Float`.
- **ALWAYS** use `Instant` (UTC) for timestamps (`TIMESTAMPTZ` in PostgreSQL).
- **ALWAYS** use constructor injection (including `@Autowired` constructors in JUnit tests). **NEVER** use field `@Autowired`.
- **NEVER** use Lombok `@Data` on JPA entities (breaks lazy proxies in `equals`/`hashCode`/`toString`). Use `@ManyToOne(fetch = FetchType.LAZY)` on associations.
- **Flyway is the single source of truth:** Keep `spring.jpa.hibernate.ddl-auto=validate` and `spring.jpa.open-in-view=false`. Schema changes require a new versioned migration in `backend/src/main/resources/db/migration/`.
- **Testing:** Use JUnit 5, Testcontainers (`postgres:16-alpine` via `@ServiceConnection`), and WireMock for AI provider stubs. Name integration test classes `*IntegrationTest.java` (not `*IT.java`) so Maven Surefire executes them. **NEVER** use H2 or mock PostgreSQL/Spring Security in integration tests.

---

## 4. Frontend Standards (Angular)
- **ALWAYS** use standalone components, strict TypeScript, and SCSS.
- Keep `rootDir: "./src"` in `frontend/tsconfig.json`.
- Consume backend APIs through typed services in dedicated feature folders; never hardcode production secrets or API keys in frontend code.

---

## 5. Mandatory Verification Before Completing Any Task
Run the relevant checks and report exact results before finishing:
- **Backend:** `cd backend && ./mvnw test` (or `.\mvnw.cmd test` on Windows) — verify `Tests run > 0`
- **Frontend:** `cd frontend && npm run build`
- **Docker:** `docker compose config`

If a command fails, fix the root cause or report the exact error—**NEVER** skip tests or silence failures.
