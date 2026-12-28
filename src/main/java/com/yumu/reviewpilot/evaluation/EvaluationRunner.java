package com.yumu.reviewpilot.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.evaluation.EvaluationDataset.EvaluationCase;
import com.yumu.reviewpilot.evaluation.EvaluationDataset.ExpectedFinding;
import com.yumu.reviewpilot.llm.LlmReviewResult;
import com.yumu.reviewpilot.llm.OpenAiCompatibleLlmReviewer;
import com.yumu.reviewpilot.rule.FindingDraft;
import com.yumu.reviewpilot.rule.RuleEngine;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Runs the seeded-defect evaluation set in rules-only, LLM-only, or hybrid
 * mode and computes precision/recall/F1. A predicted finding counts as a
 * true positive when it points at the same file and line as a labelled
 * defect (one-to-one matching). This location-based matching is simple and
 * reproducible; it does not judge whether the explanation text is correct.
 */
@Component
public class EvaluationRunner {

    private final ObjectMapper objectMapper;
    private final DiffParser diffParser;
    private final RuleEngine ruleEngine;
    private final OpenAiCompatibleLlmReviewer llmReviewer;
    private volatile EvaluationDataset dataset;

    public EvaluationRunner(ObjectMapper objectMapper,
                            DiffParser diffParser,
                            RuleEngine ruleEngine,
                            OpenAiCompatibleLlmReviewer llmReviewer) {
        this.objectMapper = objectMapper;
        this.diffParser = diffParser;
        this.ruleEngine = ruleEngine;
        this.llmReviewer = llmReviewer;
    }

    public EvaluationDataset dataset() {
        EvaluationDataset local = dataset;
        if (local == null) {
            synchronized (this) {
                if (dataset == null) {
                    dataset = loadDataset();
                }
                local = dataset;
            }
        }
        return local;
    }

    private EvaluationDataset loadDataset() {
        try (InputStream in = getClass().getResourceAsStream("/evaluation/cases.json")) {
            if (in == null) {
                throw new IllegalStateException("Evaluation dataset not found on classpath");
            }
            EvaluationDataset loaded = objectMapper.readValue(in, EvaluationDataset.class);
            List<EvaluationCase> cases = loaded.cases().stream()
                    .map(c -> new EvaluationCase(c.id(), c.category(), c.title(),
                            substituteFakeSecrets(c.diff()), c.expected()))
                    .toList();
            return new EvaluationDataset(loaded.version(), cases);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load evaluation dataset", ex);
        }
    }

    /**
     * The dataset stores placeholders instead of credential-shaped strings so
     * secret scanners do not flag the repository; the fake values are
     * assembled here at load time.
     */
    private static String substituteFakeSecrets(String diff) {
        return diff
                .replace("{{FAKE_API_KEY}}", "sk-" + "live-" + "1234567890abcdef1234567890")
                .replace("{{FAKE_PASSWORD}}", "correct-" + "horse-" + "battery-staple")
                .replace("{{FAKE_BEARER_TOKEN}}", "abcdef" + "1234567890abcdef1234567890")
                .replace("{{FAKE_GITHUB_TOKEN}}", "ghp_" + "1234567890abcdef1234567890abcdef12");
    }

    public EvaluationResult run(EvaluationMode mode) {
        EvaluationDataset data = dataset();
        if (mode != EvaluationMode.RULES && !llmReviewer.isConfigured()) {
            return new EvaluationResult(mode, "SKIPPED_LLM_NOT_CONFIGURED",
                    data.cases().size(), totalExpected(data), 0, 0, 0, totalExpected(data),
                    0, 0, 0, 0, 0, null, null, 0, List.of());
        }

        List<EvaluationResult.CaseResult> caseResults = new ArrayList<>();
        int predicted = 0;
        int tp = 0;
        int fp = 0;
        int fn = 0;
        int dropped = 0;
        long totalLatencyMs = 0;
        Integer promptTokens = null;
        Integer completionTokens = null;

        for (EvaluationCase evalCase : data.cases()) {
            long started = System.nanoTime();
            ParsedDiff parsed = diffParser.parse(evalCase.diff());
            List<FindingDraft> findings = new ArrayList<>();
            if (mode == EvaluationMode.RULES || mode == EvaluationMode.HYBRID) {
                findings.addAll(ruleEngine.review(parsed));
            }
            if (mode == EvaluationMode.LLM || mode == EvaluationMode.HYBRID) {
                LlmReviewResult llm = llmReviewer.review(parsed);
                dropped += llm.droppedFindings();
                if (llm.promptTokens() != null) {
                    promptTokens = (promptTokens == null ? 0 : promptTokens) + llm.promptTokens();
                }
                if (llm.completionTokens() != null) {
                    completionTokens = (completionTokens == null ? 0 : completionTokens)
                            + llm.completionTokens();
                }
                Set<String> ruleLocations = findings.stream()
                        .filter(f -> f.filePath() != null && f.lineNumber() != null)
                        .map(f -> f.filePath() + "|" + f.lineNumber())
                        .collect(Collectors.toSet());
                for (FindingDraft draft : llm.findings()) {
                    if (mode == EvaluationMode.HYBRID
                            && ruleLocations.contains(draft.filePath() + "|" + draft.lineNumber())) {
                        dropped++;
                        continue;
                    }
                    findings.add(draft);
                }
            }
            totalLatencyMs += (System.nanoTime() - started) / 1_000_000;

            int[] counts = match(evalCase.expected(), findings);
            caseResults.add(new EvaluationResult.CaseResult(
                    evalCase.id(), evalCase.expected().size(), findings.size(),
                    counts[0], counts[1], counts[2]));
            predicted += findings.size();
            tp += counts[0];
            fp += counts[1];
            fn += counts[2];
        }

        double precision = predicted == 0 ? 0 : (double) tp / predicted;
        double recall = totalExpected(data) == 0 ? 0 : (double) tp / totalExpected(data);
        double f1 = precision + recall == 0 ? 0 : 2 * precision * recall / (precision + recall);
        return new EvaluationResult(
                mode, "COMPLETED", data.cases().size(), totalExpected(data), predicted,
                tp, fp, fn, precision, recall, f1,
                totalLatencyMs,
                data.cases().isEmpty() ? 0 : (double) totalLatencyMs / data.cases().size(),
                promptTokens, completionTokens, dropped, List.copyOf(caseResults));
    }

    /** Returns {truePositives, falsePositives, falseNegatives}. */
    static int[] match(List<ExpectedFinding> expected, List<FindingDraft> predicted) {
        boolean[] used = new boolean[predicted.size()];
        int tp = 0;
        for (ExpectedFinding exp : expected) {
            for (int i = 0; i < predicted.size(); i++) {
                if (used[i]) {
                    continue;
                }
                FindingDraft pred = predicted.get(i);
                if (Objects.equals(exp.filePath(), pred.filePath())
                        && Objects.equals(exp.lineNumber(), pred.lineNumber())) {
                    used[i] = true;
                    tp++;
                    break;
                }
            }
        }
        return new int[]{tp, predicted.size() - tp, expected.size() - tp};
    }

    private static int totalExpected(EvaluationDataset data) {
        return data.cases().stream().mapToInt(c -> c.expected().size()).sum();
    }
}
