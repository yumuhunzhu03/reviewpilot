package com.yumu.reviewpilot.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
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
        when(llm.review(any(ParsedDiff.class),org.mockito.ArgumentMatchers.anyString())).thenReturn(new LlmReviewResult(
                List.of(), "deepseek-chat", "review-v1", 100, 20, 5, 1, 0));
        var runner = runner(llm);

        EvaluationResult hybrid = runner.run(EvaluationMode.HYBRID);
        EvaluationResult rules = runner.run(EvaluationMode.RULES);

        assertThat(hybrid.truePositives()).isEqualTo(rules.truePositives());
        assertThat(hybrid.promptTokens()).isEqualTo(30L * 100);
        assertThat(hybrid.completionTokens()).isEqualTo(30L * 20);
    }
    @Test void capturedBatchReplaysTwiceWithoutNewModelCallsAndFailsClosed(){
        OpenAiCompatibleLlmReviewer llm=mock(OpenAiCompatibleLlmReviewer.class);
        when(llm.isConfigured()).thenReturn(true);when(llm.configurationFingerprint()).thenReturn("fixture-config");
        when(llm.promptVersion()).thenReturn("fixture-prompt");when(llm.model()).thenReturn("fixture-model");
        when(llm.inputFingerprint(any())).thenReturn("fixture-input");
        when(llm.review(any(ParsedDiff.class),org.mockito.ArgumentMatchers.anyString())).thenReturn(new LlmReviewResult(List.of(),"fixture-model","fixture-prompt",20,5,3,1,0));
        var runner=runner(llm);var capture=runner.capture();
        var first=runner.replay(capture);var second=runner.replay(capture);
        assertThat(first.hybrid().truePositives()).isEqualTo(second.hybrid().truePositives());
        assertThat(first.capturePromptTokens()).isEqualTo(600L);assertThat(first.evidenceStatus()).isEqualTo("UNVERIFIED_IMPORTED_CAPTURE");assertThat(first.hybrid().promptTokens()).isNull();assertThat(first.modelCallsDuringReplay()).isZero();
        org.mockito.Mockito.verify(llm,org.mockito.Mockito.times(30)).review(any(ParsedDiff.class),org.mockito.ArgumentMatchers.anyString());
        var incomplete=new EvaluationCapture(capture.batchId(),capture.datasetVersion(),capture.datasetFingerprint(),capture.configurationFingerprint(),capture.promptVersion(),capture.model(),capture.rows().subList(0,29));
        org.assertj.core.api.Assertions.assertThatThrownBy(()->runner.replay(incomplete)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void importedCaptureRejectsUnboundedCountersAndLabelsUnverifiedEvidence(){
        OpenAiCompatibleLlmReviewer llm=mock(OpenAiCompatibleLlmReviewer.class);
        when(llm.isConfigured()).thenReturn(true);when(llm.configurationFingerprint()).thenReturn("fixture-config");
        when(llm.promptVersion()).thenReturn("fixture-prompt");when(llm.model()).thenReturn("requested");
        when(llm.inputFingerprint(any())).thenReturn("fixture-input");
        when(llm.review(any(ParsedDiff.class),org.mockito.ArgumentMatchers.anyString())).thenReturn(new LlmReviewResult(List.of(),"reported","fixture-prompt",20,5,3,1,0));
        var runner=runner(llm);var capture=runner.capture();
        assertThat(capture.rows().getFirst().providerModel()).isEqualTo("reported");
        assertThat(capture.rows().getFirst().providerModelReported()).isTrue();
        assertThat(runner.replay(capture).evidenceStatus()).isEqualTo("UNVERIFIED_IMPORTED_CAPTURE");
        var rows=new java.util.ArrayList<>(capture.rows());var first=rows.getFirst();
        rows.set(0,new EvaluationCapture.Row(first.caseId(),first.inputFingerprint(),true,first.observations(),Integer.MAX_VALUE,5,3,1,0,0,0,"reported",true));
        var invalid=new EvaluationCapture(capture.batchId(),capture.datasetVersion(),capture.datasetFingerprint(),capture.configurationFingerprint(),capture.promptVersion(),capture.model(),rows);
        org.assertj.core.api.Assertions.assertThatThrownBy(()->runner.replay(invalid)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void failedModelCaseProducesPartialCoverageRatherThanFalseCleanResult(){
        OpenAiCompatibleLlmReviewer llm=mock(OpenAiCompatibleLlmReviewer.class);when(llm.isConfigured()).thenReturn(true);
        when(llm.review(any(ParsedDiff.class),org.mockito.ArgumentMatchers.anyString())).thenThrow(new com.yumu.reviewpilot.llm.LlmReviewException("synthetic error",1)).thenReturn(new LlmReviewResult(List.of(),"fixture","fixture",20,5,1,1,0));
        var result=runner(llm).run(EvaluationMode.LLM);
        assertThat(result.status()).isEqualTo("PARTIAL");assertThat(result.failedCases()).isEqualTo(1);assertThat(result.evaluatedCases()).isEqualTo(29);assertThat(result.attempts()).isEqualTo(30);
    }
}
