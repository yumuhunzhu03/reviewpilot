package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Severity;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class DebugCodeRule implements ReviewRule {

    private static final Pattern DEBUG = Pattern.compile(
            "System\\.(out|err)\\.print|console\\.log\\s*\\(|\\.printStackTrace\\s*\\(\\s*\\)");

    @Override
    public String id() {
        return "debug-code";
    }

    @Override
    public List<FindingDraft> inspect(ParsedDiff diff) {
        return diff.files().stream()
                .flatMap(RuleSupport::addedLines)
                .filter(line -> DEBUG.matcher(line.content()).find())
                .filter(line -> !MissingTestsRule.isTestFile(line.path()))
                .map(line -> new FindingDraft(
                        id(), Severity.INFO, line.path(), line.lineNumber(),
                        "Debug output left in new code",
                        "Console/debug output in production code bypasses log levels, formatting, and redaction.",
                        RuleSupport.evidence(line.content()),
                        "Replace it with structured logging at an appropriate level, or remove it."))
                .toList();
    }
}
