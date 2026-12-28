package com.yumu.reviewpilot.evaluation;

import java.util.List;

public record EvaluationDataset(int version, List<EvaluationCase> cases) {

    public record EvaluationCase(
            String id,
            String category,
            String title,
            String diff,
            List<ExpectedFinding> expected
    ) {
    }

    public record ExpectedFinding(String filePath, Integer lineNumber, String category) {
    }
}
