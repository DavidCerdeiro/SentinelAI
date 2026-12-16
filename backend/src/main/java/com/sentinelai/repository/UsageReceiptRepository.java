package com.sentinelai.repository;

import com.sentinelai.entity.UsageReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Spring Data JPA repository for {@link UsageReceipt} audit records.
 *
 * <p><strong>PII rules (AGENTS.md, section 1):</strong></p>
 * <ul>
 *   <li>This repository MUST ONLY persist receipts built from prompts already processed by
 *       {@code PiiMaskingService}, i.e. instances created through {@link UsageReceipt#create}.</li>
 *   <li>Unmasked prompts must never reach PostgreSQL: there is no {@code raw_prompt} /
 *       {@code original_prompt} column and none may be added.</li>
 *   <li>Receipts are append-only audit data; do not log prompt contents when handling them.</li>
 * </ul>
 */
public interface UsageReceiptRepository extends JpaRepository<UsageReceipt, UUID> {
}
