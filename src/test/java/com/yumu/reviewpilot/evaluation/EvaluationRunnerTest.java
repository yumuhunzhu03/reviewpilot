package com.yumu.reviewpilot.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.llm.LlmReviewResult;
import com.yumu.reviewpilot.llm.OpenAiCompatibleLlmReviewer;
import com.yumu.reviewpilot.rule.DebugCodeRule;
import com.yumu.reviewpilot.rule.LargeChangeRule;
import com.yumu.reviewpilot.rule.MissingTestsRule;
import com.yumu.reviewpilot.rule.RuleEngine;
import com.yumu.reviewpilot.rule.SecretLeakRule;
import com.yumu.reviewpilot.rule.SwallowedExceptionRule;
import com.yumu.reviewpilot.rule.TodoResidueRule;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvaluationRunnerTest {

    private EvaluationRunner runner(OpenAiCompatibleLlmReviewer llmReviewer) {
        return new EvaluationRunner(new ObjectMapper(), new DiffParser(),
                new RuleEngine(List.of(new SecretLeakRule(), new LargeChangeRule(),
                        new MissingTestsRule(), new SwallowedExceptionRule(),
                        new TodoResidueRule(), new DebugCodeRule())), llmReviewer);
    }

    @Test
    void datasetHasThirtyCasesAndTwentyFourLabelledDefects() {
        var runner = runner(mock(OpenAiCompatibleLlmReviewer.class));

        assertThat(runner.dataset().cases()).hasSize(30);
        assertThat(runner.dataset().cases().stream()
                .mapToInt(c -> c.expected().size()).sum()).isEqualTo(24);
    }

    @Test
    void rulesModeProducesConsistentMetrics() {
        OpenAiCompatibleLlmReviewer llm = mock(OpenAiCompatibleLlmReviewer.class);
        when(llm.isConfigured()).thenReturn(false);
        var runner = runner(llm);

        EvaluationResult result = runner.run(EvaluationMode.RULES);

        System.out.printf("EVAL RULES tp=%d fp=%d fn=%d precision=%.3f recall=%.3f f1=%.3f%n",
                result.truePositives(), result.falsePositives(), result.falseNegatives(),
                result.precision(), result.recall(), result.f1());
        result.caseResults().forEach(c -> System.out.printf(
                "EVAL CASE %s expected=%d predicted=%d tp=%d fp=%d fn=%d%n",
                c.caseId(), c.expected(), c.predicted(),
                c.truePositives(), c.falsePositives(), c.falseNegatives()));

        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.truePositives() + result.falseNegatives()).isEqualTo(24);
        assertThat(result.truePositives() + result.falsePositives())
                .isEqualTo(result.predictedFindings());
        assertThat(result.truePositives()).isGreaterThanOrEqualTo(10);
    }

    @Test
    void llmModeSkipsWhenNotConfigured() {
        OpenAiCompatibleLlmReviewer llm = mock(OpenAiCompatibleLlmReviewer.class);
        when(llm.isConfigured()).thenReturn(false);
        var runner = runner(llm);

        EvaluationResult result = runner.run(EvaluationMode.LLM);

        assertThat(result.status()).isEqualTo("SKIPPED_LLM_NOT_CONFIGURED");
    }

    @Test
    void hybridModeMergesLlmFindingsAndTokens() {
        OpenAiCompatibleLlmReviewer llm = mock(OpenAiCompatibleLlmReviewer.class);
        when(llm.isConfigured()).thenReturn(true);
        when(llm.review(any(ParsedDiff.class))).thenReturn(new LlmReviewResult(
                List.of(), "deepseek-chat", "review-v1", 100, 20, 5, 1, 0));
        var runner = runner(llm);

        EvaluationResult hybrid = runner.run(EvaluationMode.HYBRID);
        EvaluationResult rules = runner.run(EvaluationMode.RULES);

        assertThat(hybrid.truePositives()).isEqualTo(rules.truePositives());
        assertThat(hybrid.promptTokens()).isEqualTo(30 * 100);
        assertThat(hybrid.completionTokens()).isEqualTo(30 * 20);
    }
}
