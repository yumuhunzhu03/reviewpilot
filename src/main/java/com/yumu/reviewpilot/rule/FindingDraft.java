package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.domain.Severity;

public record FindingDraft(
        String ruleId,
        Severity severity,
        String filePath,
        Integer lineNumber,
        String title,
        String message,
        String evidence,
        String suggestion
) {
}
