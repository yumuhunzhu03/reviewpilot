package com.yumu.reviewpilot.service;

import com.yumu.reviewpilot.domain.Finding;
import com.yumu.reviewpilot.domain.JobStatus;
import com.yumu.reviewpilot.domain.LlmCallLog;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.SourceType;
import com.yumu.reviewpilot.github.GitHubPullRequest;
import com.yumu.reviewpilot.github.GitHubPullRequestClient;
import com.yumu.reviewpilot.github.PullRequestRef;
import com.yumu.reviewpilot.repository.FindingRepository;
import com.yumu.reviewpilot.repository.LlmCallLogRepository;
import com.yumu.reviewpilot.repository.ReviewFileRepository;
import com.yumu.reviewpilot.repository.ReviewJobRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Comparator;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ReviewJobService {

    private final ReviewJobRepository jobRepository;
    private final ReviewFileRepository fileRepository;
    private final FindingRepository findingRepository;
    private final LlmCallLogRepository llmCallLogRepository;
    private final GitHubPullRequestClient gitHubClient;
    private final ReviewJobProcessor processor;

    public ReviewJobService(ReviewJobRepository jobRepository,
                            ReviewFileRepository fileRepository,
                            FindingRepository findingRepository,
                            LlmCallLogRepository llmCallLogRepository,
                            GitHubPullRequestClient gitHubClient,
                            ReviewJobProcessor processor) {
        this.jobRepository = jobRepository;
        this.fileRepository = fileRepository;
        this.findingRepository = findingRepository;
        this.llmCallLogRepository = llmCallLogRepository;
        this.gitHubClient = gitHubClient;
        this.processor = processor;
    }

    @Transactional
    public ReviewJob submitLocalDiff(String sourceRef, String diffText) {
        String hash = sha256(diffText);
        return jobRepository.findByDiffHash(hash)
                .map(existing -> {
                    if (existing.getStatus() == JobStatus.FAILED) {
                        existing.resetForRetry();
                        ReviewJob saved = jobRepository.save(existing);
                        processAfterCommit(saved.getId());
                        return saved;
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    ReviewJob saved = jobRepository.save(
                            new ReviewJob(SourceType.LOCAL_DIFF, sourceRef, hash, diffText));
                    processAfterCommit(saved.getId());
                    return saved;
                });
    }

    /**
     * Fetches a GitHub PR diff and creates a review job for its current
     * head commit. Re-submitting the same PR at the same head SHA returns
     * the existing job; a new commit creates a new review.
     */
    public ReviewJob submitGitHubPullRequest(String pullRequestUrl) {
        PullRequestRef ref = PullRequestRef.parse(pullRequestUrl);
        GitHubPullRequest pr = gitHubClient.fetch(ref);

        if (pr.headSha() != null && !pr.headSha().isBlank()) {
            var existing = jobRepository
                    .findFirstByRepositoryFullNameAndPullRequestNumberAndHeadShaOrderByCreatedAtDesc(
                            pr.repositoryFullName(), pr.number(), pr.headSha());
            if (existing.isPresent()) {
                return reuseOrRetry(existing.get());
            }
        }
        String hash = sha256(pr.diffText() + "\n" + pr.headSha());
        return jobRepository.findByDiffHash(hash)
                .map(this::reuseOrRetry)
                .orElseGet(() -> {
                    ReviewJob saved = jobRepository.save(ReviewJob.githubPullRequest(
                            pr.repositoryFullName(), pr.number(), pr.url(), pr.title(),
                            pr.headSha(), pr.baseSha(), hash, pr.diffText()));
                    processor.processAsync(saved.getId());
                    return saved;
                });
    }

    private ReviewJob reuseOrRetry(ReviewJob existing) {
        if (existing.getStatus() == JobStatus.FAILED) {
            existing.resetForRetry();
            ReviewJob saved = jobRepository.save(existing);
            processor.processAsync(saved.getId());
            return saved;
        }
        return existing;
    }

    private void processAfterCommit(UUID jobId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    processor.processAsync(jobId);
                }
            });
        } else {
            processor.processAsync(jobId);
        }
    }

    @Transactional(readOnly = true)
    public ReviewJob getJob(UUID id) {
        return jobRepository.findById(id)
                .orElseThrow(() -> new ReviewJobNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<ReviewFile> getFiles(UUID jobId) {
        return fileRepository.findByJobIdOrderByNewPathAscOldPathAsc(jobId);
    }

    @Transactional(readOnly = true)
    public List<Finding> getFindings(UUID jobId) {
        return findingRepository.findByJobId(jobId).stream()
                .sorted(Comparator
                        .comparingInt((Finding f) -> f.getSeverity().rank()).reversed()
                        .thenComparing(f -> f.getFilePath() == null ? "" : f.getFilePath())
                        .thenComparing(f -> f.getLineNumber() == null ? Integer.MAX_VALUE : f.getLineNumber())
                        .thenComparing(Finding::getRuleId))
                .toList();
    }

    @Transactional(readOnly = true)
    public LlmCallLog getLlmCallLog(UUID jobId) {
        return llmCallLogRepository.findFirstByJobIdOrderByCreatedAtDesc(jobId).orElse(null);
    }

    @Transactional(readOnly = true)
    public Page<ReviewJob> listJobs(Pageable pageable) {
        return jobRepository.findAll(pageable);
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }
}
