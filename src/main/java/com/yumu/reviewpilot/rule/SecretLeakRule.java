package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Severity;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Flags likely hard-coded credentials in added lines. Evidence is always
 * redacted before it is stored or returned, so the report never repeats a
 * secret back to the reader.
 */
@Component
public class SecretLeakRule implements ReviewRule {

    private record SecretPattern(String label, Pattern pattern) {
    }

    private static final List<SecretPattern> PATTERNS = List.of(
            new SecretPattern("private key", Pattern.compile("-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----")),
            new SecretPattern("AWS access key", Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b")),
            new SecretPattern("GitHub token", Pattern.compile("\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,}\\b|\\bgithub_pat_[A-Za-z0-9_]{20,}\\b")),
            new SecretPattern("API key", Pattern.compile("(?i)\\b(?:api[_-]?key|secret[_-]?key|access[_-]?token|auth[_-]?token)\\b\\s*[:=]\\s*[\"'][^\"'\\s]{8,}[\"']")),
            new SecretPattern("password", Pattern.compile("(?i)\\b(?:password|passwd|pwd)\\b\\s*[:=]\\s*[\"'][^\"'\\s]{4,}[\"']")),
            new SecretPattern("bearer token", Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{16,}"))
    );

    private static final List<String> PLACEHOLDER_MARKERS = List.of(
            "${", "getenv", "system.getenv", "example", "placeholder", "changeme",
            "your-", "your_", "xxxx", "dummy", "sample", "test-key", "fake");

    @Override
    public String id() {
        return "secret-leak";
    }

    @Override
    public List<FindingDraft> inspect(ParsedDiff diff) {
        return diff.files().stream()
                .flatMap(RuleSupport::addedLines)
                .filter(line -> !isPlaceholder(line.content()))
                .flatMap(line -> PATTERNS.stream()
                        .filter(pattern -> pattern.pattern().matcher(line.content()).find())
                        .findFirst()
                        .map(pattern -> new FindingDraft(
                                id(),
                                Severity.CRITICAL,
                                line.path(),
                                line.lineNumber(),
                                "Possible hard-coded " + pattern.label(),
                                "An added line appears to contain a hard-coded " + pattern.label()
                                        + ". Secrets in source code leak through history, forks, and logs.",
                                redact(line.content()),
                                "Move the value to an environment variable or secret manager, and rotate it if it was ever real."))
                        .stream())
                .toList();
    }

    private static boolean isPlaceholder(String content) {
        String lower = content.toLowerCase(Locale.ROOT);
        return PLACEHOLDER_MARKERS.stream().anyMatch(lower::contains);
    }

    static String redact(String content) {
        String redacted = content
                .replaceAll("(?i)(api[_-]?key|secret[_-]?key|access[_-]?token|auth[_-]?token|password|passwd|pwd)(\\s*[:=]\\s*)[\"'][^\"']*[\"']",
                        "$1$2\"***\"")
                .replaceAll("\\bAKIA[0-9A-Z]{16}\\b", "AKIA***")
                .replaceAll("\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,}\\b", "gh*_***")
                .replaceAll("\\bgithub_pat_[A-Za-z0-9_]{20,}\\b", "github_pat_***")
                .replaceAll("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{16,}", "Bearer ***");
        return RuleSupport.evidence(redacted);
    }
}
