package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Finding;
import com.yumu.reviewpilot.domain.FindingSource;
import com.yumu.reviewpilot.domain.LlmCallLog;
import com.yumu.reviewpilot.domain.LlmCallStatus;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.llm.LlmReviewException;
import com.yumu.reviewpilot.llm.LlmReviewResult;
import com.yumu.reviewpilot.llm.OpenAiCompatibleLlmReviewer;
import com.yumu.reviewpilot.repository.FindingRepository;
import com.yumu.reviewpilot.repository.LlmCallLogRepository;
import com.yumu.reviewpilot.repository.ReviewFileRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import com.yumu.reviewpilot.rule.FindingDraft;
import com.yumu.reviewpilot.rule.RuleEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReviewJobProcessor {

    private static final Logger log = LoggerFactory.getLogger(ReviewJobProcessor.class);

    private final ReviewJobRepository jobRepository;
    private final ReviewFileRepository fileRepository;
    private final FindingRepository findingRepository;
    private final LlmCallLogRepository llmCallLogRepository;
    private final DiffParser diffParser;
    private final RuleEngine ruleEngine;
    private final OpenAiCompatibleLlmReviewer llmReviewer;
    private final WritebackService writebackService;

    public ReviewJobProcessor(ReviewJobRepository jobRepository,
                              ReviewFileRepository fileRepository,
                              FindingRepository findingRepository,
                              LlmCallLogRepository llmCallLogRepository,
                              DiffParser diffParser,
                              RuleEngine ruleEngine,
                              OpenAiCompatibleLlmReviewer llmReviewer,
                              WritebackService writebackService) {
        this.jobRepository = jobRepository;
        this.fileRepository = fileRepository;
        this.findingRepository = findingRepository;
        this.llmCallLogRepository = llmCallLogRepository;
        this.diffParser = diffParser;
        this.ruleEngine = ruleEngine;
        this.llmReviewer = llmReviewer;
        this.writebackService = writebackService;
    }

    @Async("reviewTaskExecutor")
    @Transactional
    public void processAsync(UUID jobId) {
        process(jobId);
    }

    @Transactional
    public void process(UUID jobId) {
        ReviewJob job = jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Review job not found: " + jobId));
        try {
            job.markRunning();
            jobRepository.save(job);

            ParsedDiff parsed = diffParser.parse(job.getDiffText());
            fileRepository.deleteByJobId(jobId);
            fileRepository.saveAll(parsed.files().stream()
                    .map(file -> new ReviewFile(
                            job,
                            file.oldPath(),
                            file.newPath(),
                            file.changeType(),
                            file.additions(),
                            file.deletions(),
                            file.hunks().size(),
                            file.binary()))
                    .toList());

            List<FindingDraft> ruleFindings = ruleEngine.review(parsed);
            List<Finding> findings = new ArrayList<>(ruleFindings.stream()
                    .map(draft -> toFinding(job, draft, FindingSource.RULE))
                    .toList());

            llmCallLogRepository.deleteByJobId(jobId);
            llmCallLogRepository.save(runLlmStage(job, parsed, ruleFindings, findings));

            findingRepository.deleteByJobId(jobId);
            findingRepository.saveAll(findings);

            job.markCompleted();
            jobRepository.save(job);
            try {
                writebackService.writeback(jobId);
            } catch (RuntimeException ex) {
                // Write-back must never fail a completed review.
                log.warn("Write-back step failed for job {}: {}", jobId, ex.getMessage());
            }
        } catch (RuntimeException ex) {
            log.warn("Review job {} failed: {}", jobId, ex.getMessage());
            job.markFailed(sanitize(ex.getMessage()));
            jobRepository.save(job);
        }
    }

    /**
     * Runs the LLM stage and appends its findings. LLM failures degrade
     * gracefully: the job still completes with the deterministic rule
     * findings, and the failure is recorded in the call log.
     */
    private LlmCallLog runLlmStage(ReviewJob job, ParsedDiff parsed,
                                   List<FindingDraft> ruleFindings, List<Finding> findings) {
        if (!llmReviewer.isConfigured()) {
            return new LlmCallLog(job, LlmCallStatus.SKIPPED, llmReviewer.model(),
                    llmReviewer.promptVersion(), null, null, null, 0, 0,
                    "LLM not configured (set LLM_API_KEY to enable)");
        }
        try {
            LlmReviewResult result = llmReviewer.review(parsed);
            Set<String> ruleLocations = ruleFindings.stream()
                    .filter(f -> f.filePath() != null && f.lineNumber() != null)
                    .map(f -> f.filePath() + "|" + f.lineNumber())
                    .collect(Collectors.toSet());
            int dropped = result.droppedFindings();
            for (FindingDraft draft : result.findings()) {
                if (ruleLocations.contains(draft.filePath() + "|" + draft.lineNumber())) {
                    // Deterministic rule already covers this line; keep one finding per line.
                    dropped++;
                    continue;
                }
                findings.add(toFinding(job, draft, FindingSource.LLM));
            }
            return new LlmCallLog(job, LlmCallStatus.SUCCEEDED, result.model(),
                    result.promptVersion(), result.promptTokens(), result.completionTokens(),
                    result.latencyMs(), result.attempts(), dropped, null);
        } catch (LlmReviewException ex) {
            log.warn("LLM review failed for job {}: {}", job.getId(), ex.getMessage());
            return new LlmCallLog(job, LlmCallStatus.FAILED, llmReviewer.model(),
                    llmReviewer.promptVersion(), null, null, null,
                    ex.attempts(), 0, sanitize(ex.getMessage()));
        }
    }

    private static Finding toFinding(ReviewJob job, FindingDraft draft, FindingSource source) {
        return new Finding(
                job,
                draft.ruleId(),
                source,
                draft.severity(),
                draft.filePath(),
                draft.lineNumber(),
                draft.title(),
                draft.message(),
                draft.evidence(),
                draft.suggestion());
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "Review processing failed";
        }
        String singleLine = message.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
