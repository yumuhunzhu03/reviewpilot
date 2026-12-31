package com.yumu.reviewpilot.api;
import java.time.Instant;
import java.util.UUID;
import com.yumu.reviewpilot.domain.*;
/** Lightweight list projection. No raw diff, source evidence, or comment preview. */
public record ReviewJobSummary(UUID id,SourceType sourceType,String repositoryFullName,Integer pullRequestNumber,
        String headSha,JobStatus status,WritebackStatus writebackStatus,Instant createdAt,Instant updatedAt,boolean archived){}
