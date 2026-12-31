package com.yumu.reviewpilot.config;
import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("reviewpilot.security")
public record SecurityProperties(String adminToken, String readToken, boolean localDemo, boolean localModelEnabled, String allowedRepositories, String modelRepositories, boolean evaluationEnabled) {
    public SecurityProperties {
        adminToken = adminToken == null ? "" : adminToken.strip();
        readToken = readToken == null ? "" : readToken.strip();
        if ((!adminToken.isEmpty() && adminToken.length() < 24) || (!readToken.isEmpty() && readToken.length() < 24) || (!adminToken.isEmpty() && adminToken.equals(readToken))) throw new IllegalArgumentException("Use independent long random access tokens");
    }
    private static Set<String> names(String value) {
        if (value == null || value.isBlank()) return Set.of();
        return Arrays.stream(value.split(",")).map(String::strip).filter(v -> !v.isEmpty()).map(v -> v.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    public Set<String> allowed() { return names(allowedRepositories); }
    public boolean allows(String repository) { return repository == null || allowed().contains(repository.toLowerCase(Locale.ROOT)); }
    public boolean allowsModel(String repository, boolean localRequested) { return repository == null ? localModelEnabled && localRequested : (allows(repository) && names(modelRepositories).contains(repository.toLowerCase(Locale.ROOT))); }
    public void requireAllowed(String repository) {
        if (!allows(repository)) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Repository not allowed");
    }
}
