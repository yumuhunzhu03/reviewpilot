package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.domain.Finding;
import com.yumu.reviewpilot.domain.JobStatus;
import com.yumu.reviewpilot.domain.LlmCallLog;
import com.yumu.reviewpilot.domain.ReviewFile;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.Severity;
import com.yumu.reviewpilot.domain.SourceType;
import com.yumu.reviewpilot.domain.WritebackStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public record ReviewJobResponse(
        UUID id,
        SourceType sourceType,
        String sourceRef,
        String repositoryFullName,
        Integer pullRequestNumber,
        String pullRequestUrl,
        String pullRequestTitle,
        String headSha,
        String baseSha,
        JobStatus status,
        String errorMessage,
        Instant createdAt,
        Instant updatedAt,
        List<ReviewFileResponse> files,
        List<FindingResponse> findings,
        Map<Severity, Long> findingCounts,
        LlmCallResponse llm,
        WritebackStatus writebackStatus,
        String commentUrl,
        String commentPreview,
        String writebackError,
        boolean localModelRequested, boolean archived,int omittedRuleFindings
) {
    public static ReviewJobResponse from(ReviewJob job, List<ReviewFile> files, List<Finding> findings, LlmCallLog llmCallLog) {
        return new ReviewJobResponse(
                job.getId(),
                job.getSourceType(),
                job.getSourceRef(),
                job.getRepositoryFullName(),
                job.getPullRequestNumber(),
                job.getPullRequestUrl(),
                job.getPullRequestTitle(),
                job.getHeadSha(),
                job.getBaseSha(),
                job.getStatus(),
                job.getErrorMessage(),
                job.getCreatedAt(),
                job.getUpdatedAt(),
                files.stream().map(ReviewFileResponse::from).toList(),
                findings.stream().map(FindingResponse::from).toList(),
                findings.stream().collect(Collectors.groupingBy(Finding::getSeverity, Collectors.counting())),
                LlmCallResponse.from(llmCallLog),
                job.getWritebackStatus(),
                job.getCommentUrl(),
                job.getCommentPreview(),
                job.getWritebackError(),job.isLocalModelRequested(),job.isArchived(),job.getOmittedRuleFindings());
    }

}
