package com.yumu.reviewpilot.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "llm_call_log")
public class LlmCallLog {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id", nullable = false)
    private ReviewJob job;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private LlmCallStatus status;

    @Column(length = 128)
    private String model;

    @Column(length = 32)
    private String promptVersion;

    @Column(name = "prompt_tokens")
    private Integer promptTokens;

    @Column(name = "completion_tokens")
    private Integer completionTokens;

    @Column(name = "latency_ms")
    private Long latencyMs;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "dropped_findings", nullable = false)
    private int droppedFindings;

    private Integer invalidFindings;
    private Integer duplicateFindings;
    private Integer cappedFindings;
    private Integer mergeDropped;
    public void breakdown(int invalid,int duplicates,int capped,int merged){invalidFindings=invalid;duplicateFindings=duplicates;cappedFindings=capped;mergeDropped=merged;}
    public Integer getInvalidFindings(){return invalidFindings;}
    public Integer getDuplicateFindings(){return duplicateFindings;}
    public Integer getCappedFindings(){return cappedFindings;}
    public Integer getMergeDropped(){return mergeDropped;}
    @Column(length = 1000)
    private String errorMessage;

    @Column(nullable = false)
    private Instant createdAt;

    protected LlmCallLog() {
    }

    public LlmCallLog(ReviewJob job, LlmCallStatus status, String model, String promptVersion,
                      Integer promptTokens, Integer completionTokens, Long latencyMs,
                      int attempts, int droppedFindings, String errorMessage) {
        this.id = UUID.randomUUID();
        this.job = job;
        this.status = status;
        this.model = com.yumu.reviewpilot.config.SecretRedactor.cap(model,128);
        this.promptVersion = promptVersion;
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.latencyMs = latencyMs;
        this.attempts = attempts;
        this.droppedFindings = droppedFindings;
        this.errorMessage = com.yumu.reviewpilot.config.SecretRedactor.cap(errorMessage,1000);
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public LlmCallStatus getStatus() {
        return status;
    }

    public String getModel() {
        return model;
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public Integer getPromptTokens() {
        return promptTokens;
    }

    public Integer getCompletionTokens() {
        return completionTokens;
    }

    public Long getLatencyMs() {
        return latencyMs;
    }

    public int getAttempts() {
        return attempts;
    }

    public int getDroppedFindings() {
        return droppedFindings;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
