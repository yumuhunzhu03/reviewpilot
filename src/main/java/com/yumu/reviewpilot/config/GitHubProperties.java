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
        int maxDiffBytes,
        String webhookSecret,
        boolean writebackEnabled
) {
    public GitHubProperties {
        apiBaseUrl = (apiBaseUrl == null || apiBaseUrl.isBlank())
                ? "https://api.github.com" : apiBaseUrl.trim();
        var uri=java.net.URI.create(apiBaseUrl);
        if(uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null||
            (!"https".equalsIgnoreCase(uri.getScheme())&&!("http".equalsIgnoreCase(uri.getScheme())&&java.util.Set.of("localhost","127.0.0.1","[::1]").contains(uri.getHost()))))throw new IllegalArgumentException("Invalid GitHub API origin");
        token = token == null ? "" : token.trim();
        timeoutMs = timeoutMs <= 0 ? 30_000 : Math.min(timeoutMs,120_000);
        maxDiffBytes = maxDiffBytes <= 0 ? 2_000_000 : Math.min(maxDiffBytes, 2_000_000);
        webhookSecret = webhookSecret == null ? "" : webhookSecret.trim();
    }

    public boolean hasWebhookSecret() {
        return !webhookSecret.isBlank();
    }

    public boolean hasToken() {
        return !token.isBlank();
    }
}
