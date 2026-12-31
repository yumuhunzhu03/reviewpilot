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
import java.util.UUID;

@Entity
@Table(name = "review_file")
public class ReviewFile {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id", nullable = false)
    private ReviewJob job;

    @Column(length = 1024)
    private String oldPath;

    @Column(length = 1024)
    private String newPath;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ChangeType changeType;

    @Column(nullable = false)
    private int additions;

    @Column(nullable = false)
    private int deletions;

    @Column(nullable = false)
    private int hunkCount;

    @Column(name = "is_binary", nullable = false)
    private boolean binary;

    protected ReviewFile() {
    }

    public ReviewFile(ReviewJob job, String oldPath, String newPath, ChangeType changeType,
                      int additions, int deletions, int hunkCount, boolean binary) {
        this.id = UUID.randomUUID();
        this.job = job;
        this.oldPath = com.yumu.reviewpilot.config.SecretRedactor.cap(oldPath,1024);
        this.newPath = com.yumu.reviewpilot.config.SecretRedactor.cap(newPath,1024);
        this.changeType = changeType;
        this.additions = additions;
        this.deletions = deletions;
        this.hunkCount = hunkCount;
        this.binary = binary;
    }

    public UUID getId() {
        return id;
    }

    public String getOldPath() {
        return com.yumu.reviewpilot.config.SecretRedactor.redact(oldPath);
    }

    public String getNewPath() {
        return com.yumu.reviewpilot.config.SecretRedactor.redact(newPath);
    }

    public ChangeType getChangeType() {
        return changeType;
    }

    public int getAdditions() {
        return additions;
    }

    public int getDeletions() {
        return deletions;
    }

    public int getHunkCount() {
        return hunkCount;
    }

    public boolean isBinary() {
        return binary;
    }
}
