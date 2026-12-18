package com.sentinelai.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Typed configuration for the outbound AI client, bound from {@code sentinelai.ai.*}.
 *
 * <p>Defaults target the zero-cost local mock provider. The external HTTP adapter is selected
 * with {@code sentinelai.ai.provider=http}. The API key is only ever read from configuration
 * (environment variables in every environment) and is deliberately excluded from
 * {@link #toString()} so it cannot leak into logs.</p>
 */
@ConfigurationProperties(prefix = "sentinelai.ai")
public class AiClientProperties {

    /** Provider adapter to activate: {@code mock} (default) or {@code http}. */
    private String provider = "mock";

    /** Base URL of the OpenAI-compatible provider. */
    private String baseUrl = "https://api.openai.com";

    /** Path appended to {@link #baseUrl} for chat completions. */
    private String completionsPath = "/v1/chat/completions";

    /** Bearer token for the external provider; empty means the HTTP adapter fails fast. */
    private String apiKey = "";

    /** TCP connection timeout for outbound provider calls. */
    private Duration connectTimeout = Duration.ofSeconds(5);

    /** Socket read timeout for outbound provider calls. */
    private Duration readTimeout = Duration.ofSeconds(30);

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getCompletionsPath() {
        return completionsPath;
    }

    public void setCompletionsPath(String completionsPath) {
        this.completionsPath = completionsPath;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    /**
     * Formats configuration metadata only; the API key is reduced to a boolean flag so plaintext
     * credentials can never appear in logs.
     */
    @Override
    public String toString() {
        return "AiClientProperties{provider='" + provider + '\''
                + ", baseUrl='" + baseUrl + '\''
                + ", completionsPath='" + completionsPath + '\''
                + ", apiKeyConfigured=" + (apiKey != null && !apiKey.isBlank())
                + ", connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout
                + '}';
    }
}
