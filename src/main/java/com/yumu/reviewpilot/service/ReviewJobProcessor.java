package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.repository.ReviewFileRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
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
    private final DiffParser diffParser;

    public ReviewJobProcessor(ReviewJobRepository jobRepository,
                              ReviewFileRepository fileRepository,
                              DiffParser diffParser) {
        this.jobRepository = jobRepository;
        this.fileRepository = fileRepository;
        this.diffParser = diffParser;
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
