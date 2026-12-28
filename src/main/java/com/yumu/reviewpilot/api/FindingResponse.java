package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.domain.Finding;
import com.yumu.reviewpilot.domain.FindingSource;
import com.yumu.reviewpilot.domain.Severity;
import java.util.UUID;

public record FindingResponse(
        UUID id,
        String ruleId,
        FindingSource source,
        Severity severity,
        String filePath,
        Integer lineNumber,
        String title,
        String message,
        String evidence,
        String suggestion
) {
    static FindingResponse from(Finding finding) {
        return new FindingResponse(
                finding.getId(),
                finding.getRuleId(),
                finding.getSource(),
                finding.getSeverity(),
                finding.getFilePath(),
                finding.getLineNumber(),
                finding.getTitle(),
                finding.getMessage(),
                finding.getEvidence(),
                finding.getSuggestion());
    }
}
