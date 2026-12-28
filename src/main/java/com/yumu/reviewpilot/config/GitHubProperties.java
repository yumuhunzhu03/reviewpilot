package com.yumu.reviewpilot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * GitHub API settings. The token is optional for public repositories and
 * only ever comes from the environment; it is required for private
 * repositories and raises the API rate limit.
 */
@ConfigurationProperties(prefix = "reviewpilot.github")
public record GitHubProperties(
        String apiBaseUrl,
        String token,
        long timeoutMs,
        int maxDiffBytes
) {
    public GitHubProperties {
        apiBaseUrl = (apiBaseUrl == null || apiBaseUrl.isBlank())
                ? "https://api.github.com" : apiBaseUrl.trim();
        token = token == null ? "" : token.trim();
        timeoutMs = timeoutMs <= 0 ? 30_000 : timeoutMs;
        maxDiffBytes = maxDiffBytes <= 0 ? 2_000_000 : Math.min(maxDiffBytes, 20_000_000);
    }

    public boolean hasToken() {
        return !token.isBlank();
    }
}
