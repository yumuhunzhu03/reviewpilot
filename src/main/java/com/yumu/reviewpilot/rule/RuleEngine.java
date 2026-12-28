package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.ParsedDiff;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class RuleEngine {

    private final List<ReviewRule> rules;

    public RuleEngine(List<ReviewRule> rules) {
        this.rules = List.copyOf(rules);
    }

    public List<FindingDraft> review(ParsedDiff diff) {
        Map<String, FindingDraft> unique = new LinkedHashMap<>();
        for (ReviewRule rule : rules) {
            for (FindingDraft finding : rule.inspect(diff)) {
                unique.putIfAbsent(key(finding), finding);
            }
        }
        return unique.values().stream()
                .sorted(Comparator
                        .comparingInt((FindingDraft f) -> f.severity().rank()).reversed()
                        .thenComparing(f -> f.filePath() == null ? "" : f.filePath())
                        .thenComparing(f -> f.lineNumber() == null ? Integer.MAX_VALUE : f.lineNumber())
                        .thenComparing(FindingDraft::ruleId))
                .toList();
    }

    private static String key(FindingDraft finding) {
        return String.join("|",
                finding.ruleId(),
                String.valueOf(finding.filePath()),
                String.valueOf(finding.lineNumber()),
                finding.title());
    }
}
