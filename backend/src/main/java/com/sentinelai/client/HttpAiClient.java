package com.sentinelai.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sentinelai.entity.AiModel;
import com.sentinelai.exception.AiProviderException;
import com.sentinelai.service.pii.MaskedPrompt;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * OpenAI-compatible {@link AiClient} backed by Spring Boot 3.4's {@link RestClient}.
 *
 * <p>Active only when {@code sentinelai.ai.provider=http}. Connect and read timeouts are applied
 * explicitly through a JDK {@link HttpClient} request factory rather than relying on provider
 * defaults.</p>
 *
 * <h2>Failure mapping</h2>
 * <ul>
 *   <li>HTTP 4xx/5xx ({@link RestClientResponseException}) &rarr;
 *       {@link AiProviderException} with {@code timeout=false} and the upstream status code.</li>
 *   <li>Transport failures ({@link ResourceAccessException}) &rarr; the full cause chain is scanned
 *       for {@link SocketTimeoutException} or {@link HttpTimeoutException}; a match sets
 *       {@code timeout=true}, otherwise {@code timeout=false}.</li>
 *   <li>Malformed payloads or any other {@link RestClientException} &rarr; {@code timeout=false}.</li>
 * </ul>
 *
 * <p><strong>Zero payload logging (AGENTS.md):</strong> this class logs nothing. Requests, masked
 * prompts, completion bodies, and {@code Authorization} headers are never written to logs, and
 * exception messages contain neither credentials nor payload text.</p>
 */
@Component
@ConditionalOnProperty(prefix = "sentinelai.ai", name = "provider", havingValue = "http")
public class HttpAiClient implements AiClient {

    private static final String USER_ROLE = "user";
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(30);

    private final RestClient restClient;
    private final AiClientProperties properties;

    public HttpAiClient(RestClient.Builder restClientBuilder, AiClientProperties properties) {
        Objects.requireNonNull(restClientBuilder, "restClientBuilder must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.restClient = buildRestClient(restClientBuilder, properties);
    }

    @Override
    public AiCompletionResult complete(MaskedPrompt maskedPrompt, AiModel model) {
        Objects.requireNonNull(maskedPrompt, "maskedPrompt must not be null");
        Objects.requireNonNull(model, "model must not be null");
        requireConfiguredApiKey();

        ChatCompletionRequest request = new ChatCompletionRequest(
                model.getModelCode(),
                List.of(new ChatMessage(USER_ROLE, maskedPrompt.maskedText()))
        );

        ChatCompletionResponse response;
        try {
            response = restClient.post()
                    .uri(properties.getCompletionsPath())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(ChatCompletionResponse.class);
        } catch (RestClientResponseException exception) {
            int statusCode = exception.getStatusCode().value();
            boolean timeout = statusCode == HttpStatus.REQUEST_TIMEOUT.value()
                    || statusCode == HttpStatus.GATEWAY_TIMEOUT.value();
            throw new AiProviderException(
                    timeout
                            ? "AI provider request timed out"
                            : "AI provider returned HTTP " + statusCode,
                    timeout,
                    statusCode,
                    exception);
        } catch (ResourceAccessException exception) {
            boolean timeout = causedByTimeout(exception);
            throw new AiProviderException(
                    timeout ? "AI provider request timed out" : "Unable to reach AI provider",
                    timeout,
                    null,
                    exception);
        } catch (RestClientException exception) {
            throw new AiProviderException(
                    "AI provider response could not be processed",
                    false,
                    null,
                    exception);
        }

        return toCompletionResult(response);
    }

    private void requireConfiguredApiKey() {
        String apiKey = properties.getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new AiProviderException("AI provider API key is not configured", false, null);
        }
    }

    private static RestClient buildRestClient(RestClient.Builder builder, AiClientProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(positiveOrDefault(properties.getConnectTimeout(), DEFAULT_CONNECT_TIMEOUT))
                .build();

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(positiveOrDefault(properties.getReadTimeout(), DEFAULT_READ_TIMEOUT));

        return builder
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    private static Duration positiveOrDefault(Duration value, Duration fallback) {
        if (value == null || value.isZero() || value.isNegative()) {
            return fallback;
        }
        return value;
    }

    private static AiCompletionResult toCompletionResult(ChatCompletionResponse response) {
        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            throw new AiProviderException(
                    "AI provider response contained no completion choices", false, null);
        }

        Choice choice = response.choices().get(0);
        if (choice == null || choice.message() == null
                || choice.message().content() == null || choice.message().content().isBlank()) {
            throw new AiProviderException(
                    "AI provider response contained no completion content", false, null);
        }

        Usage usage = response.usage();
        if (usage == null || usage.promptTokens() == null || usage.completionTokens() == null) {
            throw new AiProviderException(
                    "AI provider response contained no token usage", false, null);
        }

        int inputTokens = usage.promptTokens();
        int outputTokens = usage.completionTokens();
        if (inputTokens < 0 || outputTokens < 0) {
            throw new AiProviderException(
                    "AI provider response contained invalid token usage", false, null);
        }

        return new AiCompletionResult(choice.message().content(), inputTokens, outputTokens);
    }

    /**
     * Walks the complete cause chain because both the JDK client and Spring may wrap the original
     * timeout in intermediate exceptions.
     */
    private static boolean causedByTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SocketTimeoutException || current instanceof HttpTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /** OpenAI-compatible chat completion request body. */
    record ChatCompletionRequest(String model, List<ChatMessage> messages) {
    }

    /** A single chat message in the request body. */
    record ChatMessage(String role, String content) {
    }

    /** OpenAI-compatible chat completion response body (unknown fields are ignored). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatCompletionResponse(List<Choice> choices, Usage usage) {
    }

    /** A single completion choice. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Choice(Message message) {
    }

    /** The assistant message inside a choice. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Message(String content) {
    }

    /**
     * Provider token accounting. Components are nullable {@link Integer}s so a missing field is
     * distinguished from a legitimate {@code 0}.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(@JsonProperty("prompt_tokens") Integer promptTokens,
                 @JsonProperty("completion_tokens") Integer completionTokens) {
    }
}
