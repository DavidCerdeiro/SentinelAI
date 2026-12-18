package com.sentinelai.service.budget;

import com.sentinelai.entity.AiModel;
import com.sentinelai.entity.ApiKey;
import com.sentinelai.entity.Department;
import com.sentinelai.entity.UsageReceipt;
import com.sentinelai.exception.BudgetExceededException;
import com.sentinelai.exception.DepartmentNotFoundException;
import com.sentinelai.repository.ApiKeyRepository;
import com.sentinelai.repository.DepartmentRepository;
import com.sentinelai.repository.UsageReceiptRepository;
import com.sentinelai.service.pii.MaskedPrompt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Concurrency-safe monthly budget reservation, settlement, and release service.
 *
 * <h2>Concurrency &amp; transaction design</h2>
 * <p>Each method opens a <strong>short</strong> {@link Transactional} boundary that acquires a
 * PostgreSQL row-level pessimistic write lock on {@code departments} via
 * {@link DepartmentRepository#findByIdForUpdate(UUID)} ({@code SELECT ... FOR UPDATE} /
 * {@code FOR NO KEY UPDATE}), updates {@code current_spend}, and commits immediately so the
 * database connection and row lock are <strong>never</strong> held across external AI HTTP calls:</p>
 * <ol>
 *   <li>{@link #reserveBudget(UUID, BigDecimal)} atomically verifies remaining budget and adds the
 *       estimated cost before the external AI call begins.</li>
 *   <li>{@link #settleAndRecordUsage(BudgetReservation, UUID, AiModel, MaskedPrompt, int, int, BigDecimal)}
 *       re-acquires the lock after the AI call completes, reconciles reserved vs. actual cost, and
 *       persists the immutable {@link UsageReceipt} using a compile-time-enforced
 *       {@link MaskedPrompt}.</li>
 *   <li>{@link #releaseReservation(BudgetReservation)} re-acquires the lock if the external AI call
 *       fails or aborts and subtracts the reserved estimate, clamping spend at {@code 0.000000}.</li>
 * </ol>
 *
 * <p><strong>Zero PII logging (AGENTS.md):</strong> this service never logs prompts, API keys, or
 * user payloads.</p>
 */
@Service
public class BudgetService {

    private static final int MONETARY_SCALE = 6;

    private final DepartmentRepository departmentRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final UsageReceiptRepository usageReceiptRepository;

    public BudgetService(DepartmentRepository departmentRepository,
                         ApiKeyRepository apiKeyRepository,
                         UsageReceiptRepository usageReceiptRepository) {
        this.departmentRepository = departmentRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.usageReceiptRepository = usageReceiptRepository;
    }

    /**
     * Atomically reserves {@code estimatedCost} against the department's monthly budget under a
     * pessimistic write lock so concurrent requests cannot exceed {@code monthly_budget}.
     *
     * @param departmentId  target department identifier, must not be {@code null}
     * @param estimatedCost non-negative estimated request cost (normalized to scale 6,
     *                      {@link RoundingMode#HALF_UP})
     * @return immutable {@link BudgetReservation} snapshot after persisting the reservation
     * @throws IllegalArgumentException    if {@code departmentId} is {@code null}, or
     *                                     {@code estimatedCost} is {@code null} or negative
     * @throws DepartmentNotFoundException if no department exists for {@code departmentId}
     * @throws BudgetExceededException     if {@code current_spend >= monthly_budget} or
     *                                     {@code current_spend + estimatedCost > monthly_budget}
     */
    @Transactional
    public BudgetReservation reserveBudget(UUID departmentId, BigDecimal estimatedCost) {
        if (departmentId == null) {
            throw new IllegalArgumentException("departmentId must not be null");
        }
        BigDecimal normalizedEstimate = requireNonNegativeAmount(estimatedCost, "estimatedCost");

        Department department = lockDepartment(departmentId);

        if (!department.canAccommodate(normalizedEstimate)) {
            throw new BudgetExceededException(
                    department.getId(),
                    normalizeScale(department.getCurrentSpend()),
                    normalizeScale(department.getMonthlyBudget()),
                    normalizedEstimate,
                    department.calculateUsagePercentage()
            );
        }

        department.reserveSpend(normalizedEstimate);
        departmentRepository.save(department);

        QuotaStatus quotaStatus = evaluateQuotaStatus(department);
        return new BudgetReservation(
                department.getId(),
                normalizedEstimate,
                normalizeScale(department.getCurrentSpend()),
                normalizeScale(department.getMonthlyBudget()),
                department.calculateRemainingBudget(),
                department.calculateUsagePercentage(),
                quotaStatus
        );
    }

    /**
     * Reconciles a completed AI call against its prior {@link BudgetReservation} and persists the
     * corresponding {@link UsageReceipt}.
     *
     * <p>Reconciled spend is computed as
     * {@code currentSpend - reservation.reservedAmount() + exactCost}, clamped at {@code 0.000000}.
     * If {@code exactCost} exceeds {@code reservation.reservedAmount()} (for example due to actual
     * completion tokens), the settlement still succeeds so the completed call is billed accurately;
     * the resulting {@link QuotaStatus} reflects {@link QuotaStatus#WARNING} or
     * {@link QuotaStatus#EXCEEDED} to block subsequent requests.</p>
     *
     * @param reservation  prior reservation returned by {@link #reserveBudget(UUID, BigDecimal)}
     * @param apiKeyId     identifier of the {@link ApiKey} that authenticated the request
     * @param model        AI model that served the request
     * @param maskedPrompt prompt already processed by {@code PiiMaskingService}
     * @param inputTokens  non-negative prompt token count
     * @param outputTokens non-negative completion token count
     * @param exactCost    non-negative actual cost (normalized to scale 6, {@link RoundingMode#HALF_UP})
     * @return immutable {@link BudgetSettlementResult} including receipt identifier and quota status
     * @throws IllegalArgumentException    if any argument is {@code null}, any token count or cost
     *                                     is negative, or {@code apiKeyId} does not belong to the
     *                                     reserved department
     * @throws DepartmentNotFoundException if the reserved department no longer exists
     */
    @Transactional
    public BudgetSettlementResult settleAndRecordUsage(BudgetReservation reservation,
                                                       UUID apiKeyId,
                                                       AiModel model,
                                                       MaskedPrompt maskedPrompt,
                                                       int inputTokens,
                                                       int outputTokens,
                                                       BigDecimal exactCost) {
        if (reservation == null) {
            throw new IllegalArgumentException("reservation must not be null");
        }
        if (apiKeyId == null) {
            throw new IllegalArgumentException("apiKeyId must not be null");
        }
        if (model == null) {
            throw new IllegalArgumentException("model must not be null");
        }
        if (maskedPrompt == null) {
            throw new IllegalArgumentException("maskedPrompt must not be null");
        }
        if (inputTokens < 0) {
            throw new IllegalArgumentException("inputTokens must not be negative");
        }
        if (outputTokens < 0) {
            throw new IllegalArgumentException("outputTokens must not be negative");
        }
        BigDecimal normalizedExactCost = requireNonNegativeAmount(exactCost, "exactCost");

        Department department = lockDepartment(reservation.departmentId());

        ApiKey apiKey = apiKeyRepository.findById(apiKeyId)
                .orElseThrow(() -> new IllegalArgumentException("API key not found: " + apiKeyId));
        if (!apiKey.getDepartment().getId().equals(department.getId())) {
            throw new IllegalArgumentException("API key does not belong to the reserved department");
        }

        department.reconcileSpend(reservation.reservedAmount(), normalizedExactCost);
        departmentRepository.save(department);

        UsageReceipt receipt = UsageReceipt.create(
                department,
                apiKey,
                model,
                maskedPrompt,
                inputTokens,
                outputTokens,
                normalizedExactCost
        );
        UsageReceipt savedReceipt = usageReceiptRepository.save(receipt);

        QuotaStatus quotaStatus = evaluateQuotaStatus(department);
        boolean warningActive = quotaStatus != QuotaStatus.NORMAL;

        return new BudgetSettlementResult(
                savedReceipt.getId(),
                normalizedExactCost,
                normalizeScale(department.getCurrentSpend()),
                normalizeScale(department.getMonthlyBudget()),
                department.calculateRemainingBudget(),
                department.calculateUsagePercentage(),
                quotaStatus,
                warningActive
        );
    }

    /**
     * Releases a previously reserved estimated cost after an external AI call fails or aborts.
     *
     * <p>Subtracts {@code reservation.reservedAmount()} from {@code current_spend} under a
     * pessimistic write lock, clamping at {@code 0.000000} so department balances can never become
     * negative.</p>
     *
     * @param reservation prior reservation returned by {@link #reserveBudget(UUID, BigDecimal)}
     * @throws IllegalArgumentException    if {@code reservation} is {@code null}
     * @throws DepartmentNotFoundException if the reserved department no longer exists
     */
    @Transactional
    public void releaseReservation(BudgetReservation reservation) {
        if (reservation == null) {
            throw new IllegalArgumentException("reservation must not be null");
        }

        Department department = lockDepartment(reservation.departmentId());
        department.releaseSpend(reservation.reservedAmount());
        departmentRepository.save(department);
    }

    private Department lockDepartment(UUID departmentId) {
        return departmentRepository.findByIdForUpdate(departmentId)
                .orElseThrow(() -> new DepartmentNotFoundException(departmentId));
    }

    private static QuotaStatus evaluateQuotaStatus(Department department) {
        if (department.hasReachedOrExceededBudget()) {
            return QuotaStatus.EXCEEDED;
        }
        if (department.hasReachedAlertThreshold()) {
            return QuotaStatus.WARNING;
        }
        return QuotaStatus.NORMAL;
    }

    private static BigDecimal requireNonNegativeAmount(BigDecimal value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be null");
        }
        if (value.signum() < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return normalizeScale(value);
    }

    private static BigDecimal normalizeScale(BigDecimal value) {
        return value.setScale(MONETARY_SCALE, RoundingMode.HALF_UP);
    }
}
