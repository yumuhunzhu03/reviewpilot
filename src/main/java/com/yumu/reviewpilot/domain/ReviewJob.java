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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
