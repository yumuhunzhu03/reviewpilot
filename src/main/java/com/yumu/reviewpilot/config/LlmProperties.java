package com.yumu.reviewpilot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * LLM review settings bound from {@code reviewpilot.llm.*}. The API key
 * only ever comes from the environment; when it is empty the LLM stage is
 * skipped and the deterministic rules still run.
 */
@ConfigurationProperties(prefix = "reviewpilot.llm")
public record LlmProperties(
        boolean enabled,
        String apiKey,
        String baseUrl,
        String model,
        long timeoutMs,
        int maxDiffChars,
        int maxFindings,
        int maxRetries,
        long retryBackoffMs
) {
    public LlmProperties {
        apiKey = apiKey == null ? "" : apiKey.trim();
        baseUrl = (baseUrl == null || baseUrl.isBlank())
                ? "https://api.deepseek.com" : baseUrl.trim();
        model = (model == null || model.isBlank()) ? "deepseek-chat" : model.trim();
        timeoutMs = timeoutMs <= 0 ? 60_000 : Math.min(120_000,timeoutMs);
        maxDiffChars = maxDiffChars <= 0 ? 30_000 : Math.min(maxDiffChars, 200_000);
        maxFindings = maxFindings <= 0 ? 20 : Math.min(maxFindings, 50);
        maxRetries = maxRetries < 0 ? 0 : Math.min(maxRetries, 5);
        retryBackoffMs = retryBackoffMs < 0 ? 500 : Math.min(retryBackoffMs, 30_000);
    }

    public boolean isConfigured() {
        return enabled && !apiKey.isBlank();
    }
}
