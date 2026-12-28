package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.config.GitHubProperties;
import com.yumu.reviewpilot.domain.JobStatus;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.SourceType;
import com.yumu.reviewpilot.domain.WritebackStatus;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import com.yumu.reviewpilot.github.PullRequestRef;
import com.yumu.reviewpilot.repository.FindingRepository;
import com.yumu.reviewpilot.repository.LlmCallLogRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the review report back to the pull request as a comment.
 * Write-back is dry-run by default: the Markdown preview is stored on the
 * job and nothing is posted until {@code REVIEWPILOT_WRITEBACK_ENABLED=true}
 * and a {@code GITHUB_TOKEN} with write access are configured. A job that
 * already posted its comment is never posted twice.
 */
@Service
public class WritebackService {

    private static final Logger log = LoggerFactory.getLogger(WritebackService.class);

    private final GitHubProperties properties;
    private final ReviewJobRepository jobRepository;
    private final FindingRepository findingRepository;
    private final LlmCallLogRepository llmCallLogRepository;
    private final GitHubPullRequestClient gitHubClient;
    private final ReportMarkdownRenderer renderer;

    public WritebackService(GitHubProperties properties,
                            ReviewJobRepository jobRepository,
                            FindingRepository findingRepository,
                            LlmCallLogRepository llmCallLogRepository,
                            GitHubPullRequestClient gitHubClient,
                            ReportMarkdownRenderer renderer) {
        this.properties = properties;
        this.jobRepository = jobRepository;
        this.findingRepository = findingRepository;
        this.llmCallLogRepository = llmCallLogRepository;
        this.gitHubClient = gitHubClient;
        this.renderer = renderer;
    }

    @Transactional
    public ReviewJob writeback(UUID jobId) {
        ReviewJob job = jobRepository.findById(jobId)
                .orElseThrow(() -> new ReviewJobNotFoundException(jobId));
        if (job.getSourceType() != SourceType.GITHUB_PR
                || job.getRepositoryFullName() == null
                || job.getPullRequestNumber() == null) {
            job.markWritebackSkipped();
            return jobRepository.save(job);
        }
        if (job.getWritebackStatus() == WritebackStatus.SENT) {
            return job;
        }
        if (job.getStatus() != JobStatus.COMPLETED) {
            throw new IllegalStateException("Review job is not completed yet");
        }

        String markdown = renderer.render(
                job,
                findingRepository.findByJobId(jobId),
                llmCallLogRepository.findFirstByJobIdOrderByCreatedAtDesc(jobId).orElse(null));

        if (!properties.writebackEnabled()) {
            job.markWritebackDryRun(markdown);
            return jobRepository.save(job);
        }
        if (!properties.hasToken()) {
            job.markWritebackFailed("Write-back enabled but GITHUB_TOKEN is not configured");
            return jobRepository.save(job);
        }
        try {
            String[] parts = job.getRepositoryFullName().split("/", 2);
            PullRequestRef ref = new PullRequestRef(parts[0], parts[1], job.getPullRequestNumber());
            String commentUrl = gitHubClient.createPullRequestComment(ref, markdown);
            job.markWritebackSent(commentUrl, markdown);
            log.info("Posted ReviewPilot comment for job {}: {}", jobId, commentUrl);
        } catch (RuntimeException ex) {
            log.warn("Write-back failed for job {}: {}", jobId, ex.getMessage());
            job.markWritebackFailed(sanitize(ex.getMessage()));
        }
        return jobRepository.save(job);
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "Write-back failed";
        }
        String singleLine = message.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 500 ? singleLine : singleLine.substring(0, 500);
    }
}
