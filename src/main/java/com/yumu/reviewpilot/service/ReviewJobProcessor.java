package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Finding;
import com.yumu.reviewpilot.domain.FindingSource;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.repository.FindingRepository;
import com.yumu.reviewpilot.repository.ReviewFileRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import com.yumu.reviewpilot.rule.RuleEngine;
import java.util.UUID;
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
    private final DiffParser diffParser;
    private final RuleEngine ruleEngine;

    public ReviewJobProcessor(ReviewJobRepository jobRepository,
                              ReviewFileRepository fileRepository,
                              FindingRepository findingRepository,
                              DiffParser diffParser,
                              RuleEngine ruleEngine) {
        this.jobRepository = jobRepository;
        this.fileRepository = fileRepository;
        this.findingRepository = findingRepository;
        this.diffParser = diffParser;
        this.ruleEngine = ruleEngine;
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

            findingRepository.deleteByJobId(jobId);
            findingRepository.saveAll(ruleEngine.review(parsed).stream()
                    .map(draft -> new Finding(
                            job,
                            draft.ruleId(),
                            FindingSource.RULE,
                            draft.severity(),
                            draft.filePath(),
                            draft.lineNumber(),
                            draft.title(),
                            draft.message(),
                            draft.evidence(),
                            draft.suggestion()))
                    .toList());

            job.markCompleted();
            jobRepository.save(job);
        } catch (RuntimeException ex) {
            log.warn("Review job {} failed: {}", jobId, ex.getMessage());
            job.markFailed(sanitize(ex.getMessage()));
            jobRepository.save(job);
        }
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "Review processing failed";
        }
        String singleLine = message.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
