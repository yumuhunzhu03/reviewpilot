package com.yumu.reviewpilot.evaluation;

import java.util.List;

public record EvaluationResult(
        EvaluationMode mode,
        String status,
        int cases,
        int expectedFindings,
        int predictedFindings,
        int truePositives,
        int falsePositives,
        int falseNegatives,
        double precision,
        double recall,
        double f1,
        long totalLatencyMs,
        double averageLatencyMs,
        Integer promptTokens,
        Integer completionTokens,
        int droppedFindings,
        List<CaseResult> caseResults
) {
    public record CaseResult(
            String caseId,
            int expected,
            int predicted,
            int truePositives,
            int falsePositives,
            int falseNegatives
    ) {
    }
}
