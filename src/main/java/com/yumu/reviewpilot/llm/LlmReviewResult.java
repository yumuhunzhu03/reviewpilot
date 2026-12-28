package com.yumu.reviewpilot.llm;

import com.yumu.reviewpilot.rule.FindingDraft;
import java.util.List;

public record LlmReviewResult(
        List<FindingDraft> findings,
        String model,
        String promptVersion,
        Integer promptTokens,
        Integer completionTokens,
        long latencyMs,
        int attempts,
        int droppedFindings
) {
}
