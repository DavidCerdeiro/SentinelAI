package com.sentinelai.client;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.sentinelai.entity.AiModel;
import com.sentinelai.exception.AiProviderException;
import com.sentinelai.service.pii.MaskedPrompt;
import com.sentinelai.service.pii.PiiMaskingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deterministic WireMock contract tests for {@link HttpAiClient}.
 *
 * <p>Every outbound call is served by a local {@link WireMockExtension} bound to a dynamic port;
 * no real AI provider is ever contacted. The client is instantiated directly with
 * {@link RestClient#builder()} and short timeouts so timeout and network-fault cases stay fast.</p>
 *
 * <p><strong>Privacy assertions (AGENTS.md):</strong> the happy-path tests assert that only the
 * {@link MaskedPrompt} text leaves the process (placeholders present, raw DNI/email/IBAN absent),
 * and the failure tests assert that neither the API key nor the upstream response body ever
 * appears in an {@link AiProviderException} message.</p>
 */
class HttpAiClientTest {

    private static final String COMPLETIONS_PATH = "/v1/chat/completions";

    /** Synthetic credential: never a real key, safe to assert on. */
    private static final String API_KEY = "sk-test-sentinelai-0123456789abcdef";

    /** Marker proving upstream response bodies are never echoed into exception messages. */
    private static final String UPSTREAM_SECRET_MARKER = "upstream-internal-secret-body";

    private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(500);
    private static final Duration READ_TIMEOUT = Duration.ofMillis(500);

    private static final String MODEL_CODE = "gpt-4o-mini";
    private static final String COMPLETION_CONTENT = "The masked account summary is ready.";
    private static final int PROMPT_TOKENS = 42;
    private static final int COMPLETION_TOKENS = 17;

    private static final String RAW_DNI = "12345678Z";
    private static final String RAW_EMAIL = "alice.liddell@example.com";
    private static final String RAW_IBAN = "ES9121000418450200051332";

    private static final String RAW_PROMPT = "Please review the account of " + RAW_EMAIL
            + " (DNI " + RAW_DNI + ", IBAN " + RAW_IBAN + ") and summarize the balance.";

    private static final String MASKED_PROMPT = "Please review the account of [EMAIL_1]"
            + " (DNI [DNI_1], IBAN [IBAN_1]) and summarize the balance.";

    private static final AiModel MODEL = new AiModel(
            MODEL_CODE,
            "openai",
            new BigDecimal("0.150000"),
            new BigDecimal("0.600000")
    );

    @RegisterExtension
    static final WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig()
                    .dynamicPort()
                    // Plaintext HTTP/2 (h2c) upgrades from the JDK HttpClient are rejected by
                    // WireMock's Jetty with RST_STREAM; force HTTP/1.1 for the plaintext stub.
                    .http2PlainDisabled(true))
            .build();

    private final PiiMaskingService piiMaskingService = new PiiMaskingService();

    @BeforeEach
    void resetWireMock() {
        wireMock.resetAll();
    }

    // ---------------------------------------------------------------------
    // Happy path: response parsing and outbound serialization
    // ---------------------------------------------------------------------

    @Test
    void completeReturnsContentAndTokenUsageFromValidResponse() {
        stubValidCompletion();

        AiCompletionResult result = newClient(API_KEY, READ_TIMEOUT)
                .complete(maskedPrompt(), MODEL);

        assertEquals(COMPLETION_CONTENT, result.content());
        assertEquals(PROMPT_TOKENS, result.inputTokens());
        assertEquals(COMPLETION_TOKENS, result.outputTokens());
        assertEquals(new AiCompletionResult(COMPLETION_CONTENT, PROMPT_TOKENS, COMPLETION_TOKENS),
                result);
    }

    @Test
    void outboundRequestUsesBearerAuthJsonContentTypeAndModel() {
        stubValidCompletion();

        newClient(API_KEY, READ_TIMEOUT).complete(maskedPrompt(), MODEL);

        wireMock.verify(1, postRequestedFor(urlEqualTo(COMPLETIONS_PATH))
                .withHeader("Authorization", equalTo("Bearer " + API_KEY))
                .withHeader("Content-Type", containing("application/json"))
                .withHeader("Accept", containing("application/json"))
                .withRequestBody(matchingJsonPath("$.model", equalTo(MODEL_CODE)))
                .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("user")))
                .withRequestBody(matchingJsonPath("$.messages[0].content",
                        equalTo(maskedPrompt().maskedText()))));
    }

    @Test
    void outboundRequestBodyContainsMaskedPlaceholdersAndNoRawPii() {
        stubValidCompletion();

        MaskedPrompt maskedPrompt = maskedPrompt();
        newClient(API_KEY, READ_TIMEOUT).complete(maskedPrompt, MODEL);

        // The masking service produced the expected deterministic placeholders.
        assertEquals(MASKED_PROMPT, maskedPrompt.maskedText());
        assertEquals(Map.of("DNI", 1, "EMAIL", 1, "IBAN", 1),
                maskedPrompt.redactedEntitiesSummary());

        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo(COMPLETIONS_PATH)));
        assertEquals(1, requests.size());
        String requestBody = requests.get(0).getBodyAsString();

        // Masked placeholders are transmitted...
        assertTrue(requestBody.contains("[DNI_1]"), "request body must carry the [DNI_1] placeholder");
        assertTrue(requestBody.contains("[EMAIL_1]"), "request body must carry the [EMAIL_1] placeholder");
        assertTrue(requestBody.contains("[IBAN_1]"), "request body must carry the [IBAN_1] placeholder");

        // ...and no raw PII ever leaves the process.
        assertFalse(requestBody.contains(RAW_DNI), "raw DNI must never be sent upstream");
        assertFalse(requestBody.contains(RAW_EMAIL), "raw email must never be sent upstream");
        assertFalse(requestBody.contains(RAW_IBAN), "raw IBAN must never be sent upstream");
        assertFalse(requestBody.contains("alice"), "raw email local part must never be sent upstream");
        assertFalse(requestBody.contains("@"), "request body must not contain an email separator");
        assertFalse(requestBody.contains("ES9121"), "raw IBAN prefix must never be sent upstream");
    }

    // ---------------------------------------------------------------------
    // Upstream HTTP error statuses
    // ---------------------------------------------------------------------

    @ParameterizedTest(name = "upstream HTTP {0} maps to AiProviderException with that status")
    @ValueSource(ints = {401, 429, 500, 503})
    void upstreamHttpErrorStatusIsMappedToProviderException(int status) {
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"message\":\"" + UPSTREAM_SECRET_MARKER + "\"}}")));

        AiProviderException exception = assertThrows(
                AiProviderException.class,
                () -> newClient(API_KEY, READ_TIMEOUT).complete(maskedPrompt(), MODEL)
        );

        assertFalse(exception.isTimeout(), "HTTP error responses are not timeouts");
        assertEquals(Integer.valueOf(status), exception.getUpstreamStatusCode());
        assertNoSecretLeak(exception);
        assertFalse(exception.getMessage().contains(UPSTREAM_SECRET_MARKER),
                "upstream response body must never appear in the exception message");
    }

    @ParameterizedTest(name = "upstream HTTP {0} maps to a timeout AiProviderException")
    @ValueSource(ints = {408, 504})
    void upstreamTimeoutStatusIsMappedToTimeoutProviderException(int status) {
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"message\":\"" + UPSTREAM_SECRET_MARKER + "\"}}")));

        AiProviderException exception = assertThrows(
                AiProviderException.class,
                () -> newClient(API_KEY, READ_TIMEOUT).complete(maskedPrompt(), MODEL)
        );

        assertTrue(exception.isTimeout(),
                "upstream HTTP " + status + " must be flagged as a timeout");
        assertEquals(Integer.valueOf(status), exception.getUpstreamStatusCode());
        assertNoSecretLeak(exception);
        assertFalse(exception.getMessage().contains(UPSTREAM_SECRET_MARKER),
                "upstream response body must never appear in the exception message");
    }

    // ---------------------------------------------------------------------
    // Malformed / incomplete 200 OK payloads
    // ---------------------------------------------------------------------

    static Stream<Arguments> malformedPayloads() {
        return Stream.of(
                Arguments.of("truncated-json",
                        "{\"choices\":[{\"message\":{\"content\":\"partial"),
                Arguments.of("non-json-body", "this is not json at all"),
                Arguments.of("empty-body", ""),
                Arguments.of("empty-choices",
                        "{\"choices\":[],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}"),
                Arguments.of("null-choices",
                        "{\"choices\":null,\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}"),
                Arguments.of("missing-message",
                        "{\"choices\":[{}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}"),
                Arguments.of("null-message",
                        "{\"choices\":[{\"message\":null}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}"),
                Arguments.of("missing-content",
                        "{\"choices\":[{\"message\":{}}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}"),
                Arguments.of("null-content",
                        "{\"choices\":[{\"message\":{\"content\":null}}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}"),
                Arguments.of("blank-content",
                        "{\"choices\":[{\"message\":{\"content\":\"   \"}}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}"),
                Arguments.of("missing-usage",
                        "{\"choices\":[{\"message\":{\"content\":\"hi\"}}]}"),
                Arguments.of("null-usage",
                        "{\"choices\":[{\"message\":{\"content\":\"hi\"}}],\"usage\":null}"),
                Arguments.of("missing-prompt-tokens",
                        "{\"choices\":[{\"message\":{\"content\":\"hi\"}}],\"usage\":{\"completion_tokens\":3}}"),
                Arguments.of("missing-completion-tokens",
                        "{\"choices\":[{\"message\":{\"content\":\"hi\"}}],\"usage\":{\"prompt_tokens\":3}}"),
                Arguments.of("negative-prompt-tokens",
                        "{\"choices\":[{\"message\":{\"content\":\"hi\"}}],\"usage\":{\"prompt_tokens\":-1,\"completion_tokens\":3}}"),
                Arguments.of("negative-completion-tokens",
                        "{\"choices\":[{\"message\":{\"content\":\"hi\"}}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":-2}}")
        );
    }

    @ParameterizedTest(name = "malformed 200 OK payload [{0}] fails without an upstream status")
    @MethodSource("malformedPayloads")
    void malformedPayloadIsMappedToProviderExceptionWithoutStatus(String description, String body) {
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));

        AiProviderException exception = assertThrows(
                AiProviderException.class,
                () -> newClient(API_KEY, READ_TIMEOUT).complete(maskedPrompt(), MODEL)
        );

        assertFalse(exception.isTimeout(), "a malformed payload is not a timeout");
        assertNull(exception.getUpstreamStatusCode(),
                "malformed payloads must not report an upstream HTTP status");
        assertEquals(1, wireMock.getAllServeEvents().size(),
                "the malformed 200 OK response must have reached the client before parsing failed");
        assertFalse(exception.getCause() instanceof ResourceAccessException,
                "a malformed payload must fail during response processing, not on transport");
        assertNoSecretLeak(exception);
    }

    // ---------------------------------------------------------------------
    // Transport failures
    // ---------------------------------------------------------------------

    @Test
    void readTimeoutIsMappedToTimeoutWithoutUpstreamStatus() {
        // Delay far beyond the configured 300ms read timeout.
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(okJson(validCompletionJson()).withFixedDelay(1500)));

        AiProviderException exception = assertThrows(
                AiProviderException.class,
                () -> newClient(API_KEY, Duration.ofMillis(300)).complete(maskedPrompt(), MODEL)
        );

        assertTrue(exception.isTimeout(), "a read timeout must be flagged as a timeout");
        assertNull(exception.getUpstreamStatusCode(), "a read timeout has no upstream status");
        assertNoSecretLeak(exception);
    }

    @ParameterizedTest(name = "network fault [{0}] fails without a timeout flag")
    @EnumSource(value = Fault.class, names = {"CONNECTION_RESET_BY_PEER", "EMPTY_RESPONSE"})
    void networkFaultIsMappedToProviderExceptionWithoutTimeout(Fault fault) {
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(aResponse().withFault(fault)));

        AiProviderException exception = assertThrows(
                AiProviderException.class,
                () -> newClient(API_KEY, READ_TIMEOUT).complete(maskedPrompt(), MODEL)
        );

        assertFalse(exception.isTimeout(), "a network fault must not be reported as a timeout");
        assertNull(exception.getUpstreamStatusCode(), "a network fault has no upstream status");
        assertTrue(exception.getCause() instanceof ResourceAccessException,
                "a network fault must surface as a transport failure");
        assertNoSecretLeak(exception);
    }

    // ---------------------------------------------------------------------
    // Configuration fail-fast
    // ---------------------------------------------------------------------

    @ParameterizedTest(name = "blank API key [{0}] fails fast without any HTTP call")
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void blankApiKeyFailsFastWithoutCallingProvider(String apiKey) {
        AiProviderException exception = assertThrows(
                AiProviderException.class,
                () -> newClient(apiKey, READ_TIMEOUT).complete(maskedPrompt(), MODEL)
        );

        assertFalse(exception.isTimeout(), "a missing API key is not a timeout");
        assertNull(exception.getUpstreamStatusCode(), "a missing API key has no upstream status");
        assertNotNull(exception.getMessage());
        assertFalse(exception.getMessage().toLowerCase(Locale.ROOT).contains("bearer"),
                "the Authorization scheme must not appear in the exception message");

        // Fail-fast: the provider is never contacted.
        wireMock.verify(0, postRequestedFor(urlEqualTo(COMPLETIONS_PATH)));
        assertEquals(0, wireMock.getAllServeEvents().size(),
                "WireMock must not receive any request when the API key is blank");
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private HttpAiClient newClient(String apiKey, Duration readTimeout) {
        AiClientProperties properties = new AiClientProperties();
        properties.setProvider("http");
        properties.setBaseUrl(wireMock.getRuntimeInfo().getHttpBaseUrl());
        properties.setCompletionsPath(COMPLETIONS_PATH);
        properties.setApiKey(apiKey);
        properties.setConnectTimeout(CONNECT_TIMEOUT);
        properties.setReadTimeout(readTimeout);
        return new HttpAiClient(RestClient.builder(), properties);
    }

    private MaskedPrompt maskedPrompt() {
        return piiMaskingService.mask(RAW_PROMPT);
    }

    private static void stubValidCompletion() {
        wireMock.stubFor(post(urlEqualTo(COMPLETIONS_PATH))
                .willReturn(okJson(validCompletionJson())));
    }

    private static String validCompletionJson() {
        return """
                {
                  "id": "chatcmpl-wiremock-1",
                  "object": "chat.completion",
                  "created": 1735689600,
                  "model": "gpt-4o-mini",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "The masked account summary is ready."
                      },
                      "finish_reason": "stop"
                    }
                  ],
                  "usage": {
                    "prompt_tokens": 42,
                    "completion_tokens": 17,
                    "total_tokens": 59
                  }
                }
                """;
    }

    /**
     * Asserts that a provider failure never exposes the credential, the upstream response body, or
     * raw prompt PII through its message.
     */
    private static void assertNoSecretLeak(AiProviderException exception) {
        String message = exception.getMessage();
        assertNotNull(message, "AiProviderException messages must never be null");
        assertFalse(message.contains(API_KEY), "exception message must not contain the API key");
        assertFalse(message.toLowerCase(Locale.ROOT).contains("bearer"),
                "exception message must not contain the Authorization scheme");
        assertFalse(message.contains(UPSTREAM_SECRET_MARKER),
                "exception message must not contain the upstream response body");
        assertFalse(message.contains(RAW_DNI), "exception message must not contain raw PII");
        assertFalse(message.contains(RAW_EMAIL), "exception message must not contain raw PII");
        assertFalse(message.contains(RAW_IBAN), "exception message must not contain raw PII");
    }
}
