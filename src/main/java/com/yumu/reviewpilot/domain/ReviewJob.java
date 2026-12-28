package com.yumu.reviewpilot.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "review_job")
public class ReviewJob {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private SourceType sourceType;

    @Column(length = 512)
    private String sourceRef;

    @Column(nullable = false, length = 64, unique = true)
    private String diffHash;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String diffText;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private JobStatus status;

    @Column(length = 2000)
    private String errorMessage;

    @Column(length = 256)
    private String repositoryFullName;

    private Integer pullRequestNumber;

    @Column(length = 512)
    private String pullRequestUrl;

    @Column(length = 512)
    private String pullRequestTitle;

    @Column(length = 64)
    private String headSha;

    @Column(length = 64)
    private String baseSha;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private WritebackStatus writebackStatus = WritebackStatus.NOT_REQUESTED;

    @Column(length = 512)
    private String commentUrl;

    @Column(columnDefinition = "TEXT")
    private String commentPreview;

    @Column(length = 1000)
    private String writebackError;

    private Instant writebackAt;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected ReviewJob() {
    }

    public ReviewJob(SourceType sourceType, String sourceRef, String diffHash, String diffText) {
        this.id = UUID.randomUUID();
        this.sourceType = Objects.requireNonNull(sourceType);
        this.sourceRef = sourceRef;
        this.diffHash = Objects.requireNonNull(diffHash);
        this.diffText = Objects.requireNonNull(diffText);
        this.status = JobStatus.PENDING;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public static ReviewJob githubPullRequest(String repositoryFullName, int pullRequestNumber,
                                              String pullRequestUrl, String pullRequestTitle,
                                              String headSha, String baseSha,
                                              String diffHash, String diffText) {
        ReviewJob job = new ReviewJob(SourceType.GITHUB_PR,
                repositoryFullName + "#" + pullRequestNumber, diffHash, diffText);
        job.repositoryFullName = repositoryFullName;
        job.pullRequestNumber = pullRequestNumber;
        job.pullRequestUrl = pullRequestUrl;
        job.pullRequestTitle = pullRequestTitle;
        job.headSha = headSha;
        job.baseSha = baseSha;
        return job;
    }

    public void markWritebackDryRun(String commentPreview) {
        this.writebackStatus = WritebackStatus.DRY_RUN;
        this.commentPreview = commentPreview;
        this.writebackError = null;
        this.writebackAt = Instant.now();
        touch();
    }

    public void markWritebackSent(String commentUrl, String commentPreview) {
        this.writebackStatus = WritebackStatus.SENT;
        this.commentUrl = commentUrl;
        this.commentPreview = commentPreview;
        this.writebackError = null;
        this.writebackAt = Instant.now();
        touch();
    }

    public void markWritebackFailed(String error) {
        this.writebackStatus = WritebackStatus.FAILED;
        this.writebackError = error;
        this.writebackAt = Instant.now();
        touch();
    }

    public void markWritebackSkipped() {
        this.writebackStatus = WritebackStatus.SKIPPED;
        this.writebackAt = Instant.now();
        touch();
    }

    public void markRunning() {
        transitionTo(JobStatus.RUNNING, JobStatus.PENDING);
    }

    public void markCompleted() {
        transitionTo(JobStatus.COMPLETED, JobStatus.RUNNING);
        this.errorMessage = null;
    }

    public void resetForRetry() {
        transitionTo(JobStatus.PENDING, JobStatus.FAILED);
        this.errorMessage = null;
    }

    public void markFailed(String errorMessage) {
        if (status == JobStatus.COMPLETED) {
            throw new IllegalStateException("Completed job cannot fail");
        }
        this.status = JobStatus.FAILED;
        this.errorMessage = errorMessage;
        touch();
    }

    private void transitionTo(JobStatus next, JobStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Cannot transition job from " + status + " to " + next);
        }
        this.status = next;
        touch();
    }

    private void touch() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public SourceType getSourceType() {
        return sourceType;
    }

    public String getSourceRef() {
        return sourceRef;
    }

    public String getDiffHash() {
        return diffHash;
    }

    public String getDiffText() {
        return diffText;
    }

    public JobStatus getStatus() {
        return status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getRepositoryFullName() {
        return repositoryFullName;
    }

    public Integer getPullRequestNumber() {
        return pullRequestNumber;
    }

    public String getPullRequestUrl() {
        return pullRequestUrl;
    }

    public String getPullRequestTitle() {
        return pullRequestTitle;
    }

    public String getHeadSha() {
        return headSha;
    }

    public String getBaseSha() {
        return baseSha;
    }

    public WritebackStatus getWritebackStatus() {
        return writebackStatus;
    }

    public String getCommentUrl() {
        return commentUrl;
    }

    public String getCommentPreview() {
        return commentPreview;
    }

    public String getWritebackError() {
        return writebackError;
    }

    public Instant getWritebackAt() {
        return writebackAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
