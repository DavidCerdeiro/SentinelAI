package com.sentinelai.service.pii;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PiiMaskingServiceTest {

    private final PiiMaskingService piiMaskingService = new PiiMaskingService();

    @Test
    void nullPromptThrowsIllegalArgumentException() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> piiMaskingService.mask(null)
        );

        assertTrue(exception.getMessage().contains("must not be null"));
    }

    @Test
    void emptyAndBlankPromptsReturnUnchangedWithEmptySummary() {
        for (String rawPrompt : List.of("", "   ", " \t\n ")) {
            MaskedPrompt maskedPrompt = piiMaskingService.mask(rawPrompt);

            assertEquals(rawPrompt, maskedPrompt.maskedText());
            assertTrue(maskedPrompt.redactedEntitiesSummary().isEmpty());
            assertFalse(maskedPrompt.hasRedactions());
        }
    }

    @Test
    void piiFreePromptReturnsUnchangedWithEmptySummary() {
        String rawPrompt = "Summarize the quarterly engineering roadmap in three bullets.";

        MaskedPrompt maskedPrompt = piiMaskingService.mask(rawPrompt);

        assertEquals(rawPrompt, maskedPrompt.maskedText());
        assertTrue(maskedPrompt.redactedEntitiesSummary().isEmpty());
        assertFalse(maskedPrompt.hasRedactions());
    }

    @Test
    void masksSpanishDniInCompactSpaceAndHyphenFormats() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "DNIs: 12345678Z, 12345678 Z, 12345678-Z."
        );

        assertEquals("DNIs: [DNI_1], [DNI_1], [DNI_1].", maskedPrompt.maskedText());
        assertEquals(Map.of("DNI", 3), maskedPrompt.redactedEntitiesSummary());
        assertTrue(maskedPrompt.hasRedactions());
    }

    @Test
    void masksNieAndLowercaseDniVariants() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "IDs: 12345678z, x1234567l, Y-1234567-m and Z 1234567 n."
        );

        assertEquals(
                "IDs: [DNI_1], [DNI_2], [DNI_3] and [DNI_4].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("DNI", 4), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksSyntheticDniWithInvalidChecksum() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Synthetic invalid-checksum ID: 12345678A."
        );

        assertEquals("Synthetic invalid-checksum ID: [DNI_1].", maskedPrompt.maskedText());
        assertEquals(Map.of("DNI", 1), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksSpanishIbansCompactAndGroupedWithoutSwallowingCurrency() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Pay ES9121000418450200051332 or ES79 2100 0813 6101 2345 6789 EUR now."
        );

        assertEquals("Pay [IBAN_1] or [IBAN_2] EUR now.", maskedPrompt.maskedText());
        assertEquals(Map.of("IBAN", 2), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksInternationalIbans() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "DE89370400440532013000, GB29 NWBK 6016 1331 9268 19 and "
                        + "FR7630006000011234567890189."
        );

        assertEquals("[IBAN_1], [IBAN_2] and [IBAN_3].", maskedPrompt.maskedText());
        assertEquals(Map.of("IBAN", 3), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksMixedCaseGroupedAndCompactIbans() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Accounts: Es79 nwbk 6016 1331 9268 19, de89 3704 0044 0532 0130 00 "
                        + "and es91 2100 0418 4502 0005 1332."
        );

        assertEquals(
                "Accounts: [IBAN_1], [IBAN_2] and [IBAN_3].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("IBAN", 3), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksMixedCaseCompactIbans() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Compact: es9121000418450200051332, De89370400440532013000."
        );

        assertEquals("Compact: [IBAN_1], [IBAN_2].", maskedPrompt.maskedText());
        assertEquals(Map.of("IBAN", 2), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void deduplicatesMixedCaseIbanVariants() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Accounts Es79 nwbk 6016 1331 9268 19, ES79 NWBK 6016 1331 9268 19 "
                        + "and es79nwbk60161331926819."
        );

        assertEquals(
                "Accounts [IBAN_1], [IBAN_1] and [IBAN_1].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("IBAN", 3), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void mixedCaseIbansDoNotSwallowTrailingWordsOrCurrency() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Pay de89 3704 0044 0532 0130 00 EUR now and "
                        + "es91 2100 0418 4502 0005 1332 tomorrow."
        );

        assertEquals(
                "Pay [IBAN_1] EUR now and [IBAN_2] tomorrow.",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("IBAN", 2), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksMixedCaseIbanInLongPromptQuicklyWithoutReDoS() {
        String iban = "Es79 nwbk 6016 1331 9268 19";
        StringBuilder rawPrompt = new StringBuilder(32_000);
        rawPrompt.append("ES91").append(" A".repeat(10_000));
        String filler = "Quarterly roadmap without personal data. ";
        int targetLength = 32_000 - iban.length() - 1;
        while (rawPrompt.length() < targetLength) {
            rawPrompt.append(filler);
        }
        rawPrompt.setLength(targetLength);
        rawPrompt.append(' ').append(iban);

        String prompt = rawPrompt.toString();
        assertEquals(32_000, prompt.length());

        MaskedPrompt maskedPrompt = assertTimeoutPreemptively(
                Duration.ofSeconds(2),
                () -> piiMaskingService.mask(prompt)
        );

        assertTrue(maskedPrompt.maskedText().contains("[IBAN_1]"));
        assertFalse(maskedPrompt.maskedText().contains(iban));
        assertEquals(Map.of("IBAN", 1), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksEmailsCaseInsensitivelyPreservingSurroundingPunctuation() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Contact <User@Example.COM> or Email:user@example.com."
        );

        assertEquals("Contact <[EMAIL_1]> or Email:[EMAIL_1].", maskedPrompt.maskedText());
        assertEquals(Map.of("EMAIL", 2), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksSpanishLocalPhoneNumbers() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Calls: 612345678, 712 345 678, 812-345-678, 912 345 678."
        );

        assertEquals(
                "Calls: [PHONE_1], [PHONE_2], [PHONE_3], [PHONE_4].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("PHONE", 4), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksSpanishPhoneNumbersWithCountryPrefix() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Prefixed: +34 612 345 678, +34612345678, "
                        + "0034 612 345 678, 0034612345678."
        );

        assertEquals(
                "Prefixed: [PHONE_1], [PHONE_1], [PHONE_2], [PHONE_2].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("PHONE", 4), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void masksInternationalPhoneNumbersWithPlusPrefix() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "International: +1 415 555 2671, +44 20 7946 0958, +34 612 345 678."
        );

        assertEquals(
                "International: [PHONE_1], [PHONE_2], [PHONE_3].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("PHONE", 3), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void doesNotCorruptYearsDecimalsOrCurrencyAmounts() {
        String rawPrompt = "Years 2024-2026; decimals 10.612345678; "
                + "prices 612345678.50; amounts 1500 EUR and 612345678 EUR.";

        MaskedPrompt maskedPrompt = piiMaskingService.mask(rawPrompt);

        assertEquals(rawPrompt, maskedPrompt.maskedText());
        assertTrue(maskedPrompt.redactedEntitiesSummary().isEmpty());
        assertFalse(maskedPrompt.hasRedactions());
    }

    @Test
    void doesNotCorruptHyphenatedIdsOrExistingPlaceholders() {
        String rawPrompt = "Refs AB-1234-5678 and 123-456-789; "
                + "placeholders [DNI_1], [IBAN_1], [EMAIL_1], [PHONE_1].";

        MaskedPrompt maskedPrompt = piiMaskingService.mask(rawPrompt);

        assertEquals(rawPrompt, maskedPrompt.maskedText());
        assertTrue(maskedPrompt.redactedEntitiesSummary().isEmpty());
        assertFalse(maskedPrompt.hasRedactions());
    }

    @Test
    void deduplicatesDniValuesAndIncrementsDistinctValues() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "IDs: 12345678Z, 12345678-z and 87654321B."
        );

        assertEquals("IDs: [DNI_1], [DNI_1] and [DNI_2].", maskedPrompt.maskedText());
        assertEquals(Map.of("DNI", 3), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void deduplicatesEmailValuesCaseInsensitivelyAndIncrementsDistinctValues() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Write to Alice@Example.com, alice@example.com, and bob@example.org."
        );

        assertEquals(
                "Write to [EMAIL_1], [EMAIL_1], and [EMAIL_2].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("EMAIL", 3), maskedPrompt.redactedEntitiesSummary());
        assertEquals(1, maskedPrompt.redactedEntitiesSummary().size());
    }

    @Test
    void deduplicatesPhoneValuesAcrossSpacingAndHyphens() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Call 612 345 678, 612-345-678 or 699 888 777."
        );

        assertEquals(
                "Call [PHONE_1], [PHONE_1] or [PHONE_2].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("PHONE", 3), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void deduplicatesIbanValuesAcrossCompactAndGroupedFormats() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Accounts ES91 2100 0418 4502 0005 1332 and ES9121000418450200051332 "
                        + "and DE89370400440532013000."
        );

        assertEquals(
                "Accounts [IBAN_1] and [IBAN_1] and [IBAN_2].",
                maskedPrompt.maskedText()
        );
        assertEquals(Map.of("IBAN", 3), maskedPrompt.redactedEntitiesSummary());
    }

    @Test
    void mixedPromptDeduplicatesCountsOccurrencesAndRemovesAllOriginalPii() {
        List<String> sensitiveSubstrings = List.of(
                "ES91 2100 0418 4502 0005 1332",
                "ES9121000418450200051332",
                "Alice@Example.com",
                "alice@example.com",
                "12345678-z",
                "12345678Z",
                "612 345 678",
                "612-345-678"
        );

        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Pay IBAN ES91 2100 0418 4502 0005 1332 for Alice@Example.com "
                        + "or alice@example.com; DNI 12345678-z; "
                        + "call 612 345 678 or 612-345-678."
        );

        assertEquals(
                "Pay IBAN [IBAN_1] for [EMAIL_1] or [EMAIL_1]; DNI [DNI_1]; "
                        + "call [PHONE_1] or [PHONE_1].",
                maskedPrompt.maskedText()
        );
        assertEquals(
                Map.of("IBAN", 1, "EMAIL", 2, "DNI", 1, "PHONE", 2),
                maskedPrompt.redactedEntitiesSummary()
        );
        assertTrue(maskedPrompt.hasRedactions());
        for (String sensitive : sensitiveSubstrings) {
            assertFalse(
                    maskedPrompt.maskedText().contains(sensitive),
                    "Masked prompt must not contain original PII: " + sensitive
            );
        }
    }

    @Test
    void redactedEntitiesSummaryIsUnmodifiable() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask("Email a@b.co");
        Map<String, Integer> summary = maskedPrompt.redactedEntitiesSummary();

        assertThrows(UnsupportedOperationException.class, () -> summary.put("EMAIL", 99));

        Map<String, Integer> emptySummary = piiMaskingService
                .mask("No personal data here")
                .redactedEntitiesSummary();
        assertThrows(UnsupportedOperationException.class, () -> emptySummary.put("DNI", 1));
    }

    @Test
    void maskedPromptToStringNeverExposesPromptText() {
        MaskedPrompt maskedPrompt = piiMaskingService.mask(
                "Discuss Project Phoenix with alice@example.com and 12345678Z."
        );

        String description = maskedPrompt.toString();

        assertTrue(description.contains("MaskedPrompt"));
        assertTrue(description.contains("hasRedactions=true"));
        assertFalse(description.contains("Project Phoenix"));
        assertFalse(description.contains("alice@example.com"));
        assertFalse(description.contains("12345678Z"));
        assertFalse(description.contains(maskedPrompt.maskedText()));

        MaskedPrompt plainPrompt = piiMaskingService.mask("Confidential roadmap for 2027");
        String plainDescription = plainPrompt.toString();

        assertTrue(plainDescription.contains("hasRedactions=false"));
        assertFalse(plainDescription.contains("Confidential roadmap for 2027"));
        assertFalse(plainDescription.contains(plainPrompt.maskedText()));
    }
}
