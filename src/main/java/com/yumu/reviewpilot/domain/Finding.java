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
@Table(name = "finding")
public class Finding {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id", nullable = false)
    private ReviewJob job;

    @Column(nullable = false, length = 64)
    private String ruleId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private FindingSource source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Severity severity;

    @Column(length = 1024)
    private String filePath;

    @Column(name = "line_number")
    private Integer lineNumber;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(nullable = false, length = 2000)
    private String message;

    @Column(length = 1000)
    private String evidence;

    @Column(length = 1000)
    private String suggestion;

    @Column(nullable = false)
    private Instant createdAt;

    protected Finding() {
    }

    public Finding(ReviewJob job, String ruleId, FindingSource source, Severity severity,
                   String filePath, Integer lineNumber, String title, String message,
                   String evidence, String suggestion) {
        this.id = UUID.randomUUID();
        this.job = job;
        this.ruleId = ruleId;
        this.source = source;
        this.severity = severity;
        this.filePath = com.yumu.reviewpilot.config.SecretRedactor.cap(filePath,1024);
        this.lineNumber = lineNumber;
        this.title = com.yumu.reviewpilot.config.SecretRedactor.cap(title,255);
        this.message = com.yumu.reviewpilot.config.SecretRedactor.cap(message,2000);
        this.evidence = com.yumu.reviewpilot.config.SecretRedactor.cap(evidence,1000);
        this.suggestion = com.yumu.reviewpilot.config.SecretRedactor.cap(suggestion,1000);
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getRuleId() {
        return ruleId;
    }

    public FindingSource getSource() {
        return source;
    }

    public Severity getSeverity() {
        return severity;
    }

    public String getFilePath() {
        return com.yumu.reviewpilot.config.SecretRedactor.redact(filePath);
    }

    public Integer getLineNumber() {
        return lineNumber;
    }

    public String getTitle() {
        return com.yumu.reviewpilot.config.SecretRedactor.redact(title);
    }

    public String getMessage() {
        return com.yumu.reviewpilot.config.SecretRedactor.redact(message);
    }

    public String getEvidence() {
        return com.yumu.reviewpilot.config.SecretRedactor.redact(evidence);
    }

    public String getSuggestion() {
        return com.yumu.reviewpilot.config.SecretRedactor.redact(suggestion);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
