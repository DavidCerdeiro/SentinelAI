package com.sentinelai.service.pii;

import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stateless service that detects and masks Personally Identifiable Information (PII) in prompts
 * before they can be forwarded to external AI providers or persisted in PostgreSQL.
 *
 * <h2>Detection order (most specific first)</h2>
 * <ol>
 *   <li><strong>IBAN</strong> ({@code [IBAN_n]}): Spanish ({@code ES} + 22 digits) and
 *       international IBANs with or without spaces/hyphens, validated to a normalized length of
 *       15–34 alphanumeric characters (and sufficient digits to avoid false positives on prose or
 *       plain codes).</li>
 *   <li><strong>EMAIL</strong> ({@code [EMAIL_n]}): case-insensitive standard email addresses.</li>
 *   <li><strong>DNI / NIE</strong> ({@code [DNI_n]}): Spanish DNI (8 digits + optional
 *       space/hyphen + letter) and NIE ({@code X/Y/Z} + optional space/hyphen + 7 digits +
 *       optional space/hyphen + letter), case-insensitive, without modulo-23 checksum filtering
 *       so synthetic or typoed IDs are still masked.</li>
 *   <li><strong>PHONE</strong> ({@code [PHONE_n]}): Spanish numbers (optional {@code +34}/{@code 0034},
 *       starting with {@code 6/7/8/9}, optional spaces/hyphens) and international numbers with an
 *       explicit {@code +} prefix (8–15 digits), with boundary guards so years, prices/currencies,
 *       decimal values, and {@code [TYPE_n]} placeholders are not matched.</li>
 * </ol>
 *
 * <h2>Deduplication and summary counts</h2>
 * <p>Within a single {@link #mask(String)} call, matched values are normalized before placeholder
 * assignment (uppercase with spaces/hyphens stripped for IBAN/DNI and spaces/hyphens/parentheses
 * stripped for PHONE; lowercase for EMAIL). Identical normalized entities reuse the same 1-based
 * placeholder (for example, {@code Alice@Example.com} and {@code alice@example.com} both map to
 * {@code [EMAIL_1]}).</p>
 *
 * <p>{@link MaskedPrompt#redactedEntitiesSummary()} records the <strong>total number of redacted
 * occurrences</strong> per PII category (not distinct entities), omitting categories with zero
 * matches. For example, if the same email address appears twice, the masked text contains
 * {@code [EMAIL_1]} twice and the summary contains {@code {"EMAIL": 2}}.</p>
 *
 * <p><strong>Zero PII logging (AGENTS.md):</strong> this service never logs raw prompts or matched
 * entities at any log level.</p>
 */
@Service
public class PiiMaskingService {

    static final String TYPE_IBAN = "IBAN";
    static final String TYPE_EMAIL = "EMAIL";
    static final String TYPE_DNI = "DNI";
    static final String TYPE_PHONE = "PHONE";

    private static final int IBAN_MIN_LENGTH = 15;
    private static final int IBAN_MAX_LENGTH = 34;
    private static final int IBAN_MIN_DIGITS = 6;

    private static final int INTERNATIONAL_PHONE_MIN_DIGITS = 8;
    private static final int INTERNATIONAL_PHONE_MAX_DIGITS = 15;

    /**
     * IBAN matcher covering mixed-case Spanish/international IBANs in compact or grouped
     * (spaces/hyphens) form, plus any-case all-numeric BBAN IBANs (including Spanish
     * ES + 22 digits). Trailing grouped segments must contain at least one digit so following
     * words such as "EUR" or "now" are never swallowed. All quantifiers are bounded to the
     * maximum IBAN length to prevent catastrophic backtracking (ReDoS). Normalized length
     * (15-34) and minimum digit count are enforced post-match.
     */
    private static final Pattern IBAN_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_@])(?:"
                    + "[A-Za-z]{2}\\d{2}(?:"
                    + "[A-Za-z0-9]{11,30}"
                    + "|(?:[ -]?[A-Za-z]{1,4})?(?:[ -](?=[A-Za-z0-9]{0,29}\\d)[A-Za-z0-9]{1,30}){1,30}"
                    + "|(?:[ -]?\\d){11,30}"
                    + ")"
                    + ")(?![A-Za-z0-9_@])"
    );

    /**
     * Case-insensitive standard email address matcher with boundary guards that preserve
     * surrounding punctuation (such as trailing sentence periods or angle brackets).
     */
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9._%+@-])"
                    + "[A-Za-z0-9](?:[A-Za-z0-9._%+-]{0,62}[A-Za-z0-9])?"
                    + "@"
                    + "(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}"
                    + "(?![A-Za-z0-9_-]|\\.[A-Za-z0-9])"
    );

    /**
     * Case-insensitive Spanish DNI (8 digits + optional space/hyphen + letter) and
     * NIE (X/Y/Z + optional space/hyphen + 7 digits + optional space/hyphen + letter).
     * Intentionally omits modulo-23 checksum validation so synthetic or typoed IDs are still masked.
     */
    private static final Pattern DNI_NIE_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_])(?:\\d{8}[ -]?[A-Za-z]|[XYZxyz][ -]?\\d{7}[ -]?[A-Za-z])(?![A-Za-z0-9_])"
    );

    /**
     * Phone number matcher covering:
     * 1) Spanish numbers with optional +34 / 0034 prefix, starting with 6/7/8/9 (9 local digits).
     * 2) International numbers with an explicit '+' prefix (8-15 digits enforced post-match).
     * Boundary guards exclude years, decimals, prices/currencies, hyphenated IDs, and [TYPE_n] placeholders.
     */
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_+€$£¥])(?<!\\d[.,-])(?:"
                    + "(?:(?:\\+|00)34[ -]?)?[6789](?:[ -]?\\d){8}"
                    + "|\\+[1-9]\\d{0,2}(?:[ -]?\\(\\d{1,5}\\))?(?:[ -]?\\d){5,14}"
                    + ")(?![A-Za-z0-9_€$£¥])(?![.,-]\\d)(?! ?(?:[€$£¥]|(?i:EUR|USD|GBP)\\b))"
    );

    private static final Pattern SPACES_AND_HYPHENS = Pattern.compile("[ -]");
    private static final Pattern PHONE_SEPARATORS = Pattern.compile("[ ()-]");

    /**
     * Masks all supported PII entities in {@code rawPrompt} and returns an immutable
     * {@link MaskedPrompt} value object.
     *
     * @param rawPrompt raw user prompt; must not be {@code null}
     * @return immutable {@link MaskedPrompt} containing the masked text and occurrence summary
     * @throws IllegalArgumentException if {@code rawPrompt} is {@code null}
     */
    public MaskedPrompt mask(String rawPrompt) {
        if (rawPrompt == null) {
            throw new IllegalArgumentException("rawPrompt must not be null");
        }
        if (rawPrompt.isBlank()) {
            return new MaskedPrompt(rawPrompt, Map.of());
        }

        Map<String, Integer> summary = new LinkedHashMap<>();

        String masked = rawPrompt;
        masked = applyPattern(masked, IBAN_PATTERN, TYPE_IBAN,
                PiiMaskingService::normalizeIbanOrDni, PiiMaskingService::isValidIban, summary);
        masked = applyPattern(masked, EMAIL_PATTERN, TYPE_EMAIL,
                PiiMaskingService::normalizeEmail, candidate -> true, summary);
        masked = applyPattern(masked, DNI_NIE_PATTERN, TYPE_DNI,
                PiiMaskingService::normalizeIbanOrDni, candidate -> true, summary);
        masked = applyPattern(masked, PHONE_PATTERN, TYPE_PHONE,
                PiiMaskingService::normalizePhone, PiiMaskingService::isValidPhone, summary);

        return new MaskedPrompt(masked, summary);
    }

    private static String applyPattern(
            String input,
            Pattern pattern,
            String entityType,
            Function<String, String> normalizer,
            Predicate<String> validator,
            Map<String, Integer> summary
    ) {
        Matcher matcher = pattern.matcher(input);
        if (!matcher.find()) {
            return input;
        }

        Map<String, String> placeholderByNormalizedValue = new HashMap<>();
        StringBuilder result = new StringBuilder(input.length());
        int occurrenceCount = 0;

        do {
            String rawMatch = matcher.group();
            String normalized = normalizer.apply(rawMatch);
            if (!validator.test(normalized)) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(rawMatch));
                continue;
            }

            String placeholder = placeholderByNormalizedValue.computeIfAbsent(
                    normalized,
                    ignored -> "[" + entityType + "_" + (placeholderByNormalizedValue.size() + 1) + "]"
            );
            matcher.appendReplacement(result, Matcher.quoteReplacement(placeholder));
            occurrenceCount++;
        } while (matcher.find());

        matcher.appendTail(result);

        if (occurrenceCount > 0) {
            summary.put(entityType, occurrenceCount);
        }
        return result.toString();
    }

    private static String normalizeIbanOrDni(String rawMatch) {
        return SPACES_AND_HYPHENS.matcher(rawMatch).replaceAll("").toUpperCase(Locale.ROOT);
    }

    private static String normalizeEmail(String rawMatch) {
        return rawMatch.toLowerCase(Locale.ROOT);
    }

    private static String normalizePhone(String rawMatch) {
        return PHONE_SEPARATORS.matcher(rawMatch).replaceAll("").toUpperCase(Locale.ROOT);
    }

    private static boolean isValidIban(String normalizedIban) {
        int length = normalizedIban.length();
        if (length < IBAN_MIN_LENGTH || length > IBAN_MAX_LENGTH) {
            return false;
        }
        return countAsciiDigits(normalizedIban) >= IBAN_MIN_DIGITS;
    }

    private static boolean isValidPhone(String normalizedPhone) {
        int digits = countAsciiDigits(normalizedPhone);
        if (normalizedPhone.startsWith("+")) {
            return digits >= INTERNATIONAL_PHONE_MIN_DIGITS && digits <= INTERNATIONAL_PHONE_MAX_DIGITS;
        }
        // Spanish local (9 digits) or 0034-prefixed Spanish number (13 digits).
        return digits == 9 || digits == 13;
    }

    private static int countAsciiDigits(String value) {
        int digits = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                digits++;
            }
        }
        return digits;
    }
}
