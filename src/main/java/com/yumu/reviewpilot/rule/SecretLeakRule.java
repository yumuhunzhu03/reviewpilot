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
            new SecretPattern("credential", Pattern.compile(Pattern.quote(com.yumu.reviewpilot.config.SecretRedactor.MARKER))),
            new SecretPattern("private key", Pattern.compile("-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----")),
            new SecretPattern("AWS access key", Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b")),
            new SecretPattern("GitHub token", Pattern.compile("\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,}\\b|\\bgithub_pat_[A-Za-z0-9_]{20,}\\b")),
            new SecretPattern("API key", Pattern.compile("(?i)\\b(?:api[_-]?key|secret[_-]?key|access[_-]?token|auth[_-]?token)\\b\\s*[:=]\\s*[\"'][^\"'\\s]{8,}[\"']")),
            new SecretPattern("password", Pattern.compile("(?i)\\b(?:password|passwd|pwd)\\b\\s*[:=]\\s*[\"'][^\"'\\s]{4,}[\"']")),
            new SecretPattern("bearer token", Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{16,}"))
    );


    @Override
    public String id() {
        return "secret-leak";
    }

    @Override
    public List<FindingDraft> inspect(ParsedDiff diff) {
        return diff.files().stream()
                .flatMap(RuleSupport::addedLines)
                .flatMap(line -> PATTERNS.stream()
                        .filter(pattern -> hasRealMatch(pattern.pattern(),line.content()) || hasRealMatch(pattern.pattern(),com.yumu.reviewpilot.config.SecretRedactor.redact(line.content())))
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

    private static boolean hasRealMatch(Pattern pattern,String line) {
        var matcher=pattern.matcher(line);
        while(matcher.find()){
            String match=matcher.group();
            if(match.contains(com.yumu.reviewpilot.config.SecretRedactor.MARKER))return true;
            int first=match.indexOf('"'),last=match.lastIndexOf('"');
            if(first<0){first=match.indexOf((char)39);last=match.lastIndexOf((char)39);}
            String value=first>=0&&last>first?match.substring(first+1,last).toLowerCase(Locale.ROOT):"";
            if(value.startsWith("${")||java.util.Set.of("example","placeholder","changeme","dummy","sample","fake","test-key","your-api-key","your_api_key").contains(value))continue;
            return true;
        }
        return false;
    }

    static String redact(String content) { return RuleSupport.evidence(com.yumu.reviewpilot.config.SecretRedactor.redact(content)); }
}
