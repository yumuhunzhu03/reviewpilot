package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.domain.JobStatus;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.SourceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ReviewJobResponse(
        UUID id,
        SourceType sourceType,
        String sourceRef,
        JobStatus status,
        String errorMessage,
        Instant createdAt,
        Instant updatedAt,
        List<ReviewFileResponse> files
) {
    static ReviewJobResponse from(ReviewJob job, List<ReviewFile> files) {
        return new ReviewJobResponse(
                job.getId(),
                job.getSourceType(),
                job.getSourceRef(),
                job.getStatus(),
                job.getErrorMessage(),
                job.getCreatedAt(),
                job.getUpdatedAt(),
                files.stream().map(ReviewFileResponse::from).toList());
    }

    static ReviewJobResponse summary(ReviewJob job) {
        return from(job, List.of());
    }
}
