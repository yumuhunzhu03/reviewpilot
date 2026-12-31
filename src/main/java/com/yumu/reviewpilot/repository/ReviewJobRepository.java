package com.yumu.reviewpilot.repository;

import com.yumu.reviewpilot.domain.ReviewJob;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReviewJobRepository extends JpaRepository<ReviewJob, UUID> {

    @org.springframework.data.jpa.repository.Query("select new com.yumu.reviewpilot.api.ReviewJobSummary(j.id,j.sourceType,j.repositoryFullName,j.pullRequestNumber,j.headSha,j.status,j.writebackStatus,j.createdAt,j.updatedAt,j.archived) from ReviewJob j where j.repositoryFullName is null")
    org.springframework.data.domain.Page<com.yumu.reviewpilot.api.ReviewJobSummary> findLocalSummaries(org.springframework.data.domain.Pageable pageable);
    @org.springframework.data.jpa.repository.Query("select new com.yumu.reviewpilot.api.ReviewJobSummary(j.id,j.sourceType,j.repositoryFullName,j.pullRequestNumber,j.headSha,j.status,j.writebackStatus,j.createdAt,j.updatedAt,j.archived) from ReviewJob j where j.repositoryFullName is null or lower(j.repositoryFullName) in :repos")
    org.springframework.data.domain.Page<com.yumu.reviewpilot.api.ReviewJobSummary> findVisibleSummaries(@org.springframework.data.repository.query.Param("repos") java.util.Set<String> repos, org.springframework.data.domain.Pageable pageable);
    long countByArchivedFalse();
    long countByStatusIn(java.util.Collection<com.yumu.reviewpilot.domain.JobStatus> statuses);

    @org.springframework.data.jpa.repository.Query("select j.id from ReviewJob j where (j.status=com.yumu.reviewpilot.domain.JobStatus.PENDING and (j.leaseUntil is null or j.leaseUntil<:now)) or (j.status=com.yumu.reviewpilot.domain.JobStatus.RUNNING and (j.leaseUntil is null or j.leaseUntil < :now)) order by j.createdAt")
    java.util.List<UUID> recoverable(@org.springframework.data.repository.query.Param("now") java.time.Instant now,org.springframework.data.domain.Pageable page);
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("update ReviewJob j set j.status=com.yumu.reviewpilot.domain.JobStatus.RUNNING, j.leaseOwner=:owner,j.leaseUntil=:until,j.updatedAt=:now,j.version=j.version+1 where j.id=:id and ((j.status=com.yumu.reviewpilot.domain.JobStatus.PENDING and (j.leaseUntil is null or j.leaseUntil<:now)) or (j.status=com.yumu.reviewpilot.domain.JobStatus.RUNNING and (j.leaseUntil is null or j.leaseUntil<:now)))")
    int claim(@org.springframework.data.repository.query.Param("id") UUID id,@org.springframework.data.repository.query.Param("owner") String owner,@org.springframework.data.repository.query.Param("now") java.time.Instant now,@org.springframework.data.repository.query.Param("until") java.time.Instant until);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select j from ReviewJob j where j.id=:id")
    Optional<ReviewJob> lockJob(@org.springframework.data.repository.query.Param("id") UUID id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_READ)
    @org.springframework.data.jpa.repository.Query("select j from ReviewJob j where j.id=:id")
    Optional<ReviewJob> readJob(@org.springframework.data.repository.query.Param("id") UUID id);

    Optional<ReviewJob> findByDiffHash(String diffHash);

    Optional<ReviewJob> findFirstByRepositoryFullNameIgnoreCaseAndPullRequestNumberAndHeadShaAndBaseShaOrderByCreatedAtDesc(
            String repositoryFullName, Integer pullRequestNumber, String headSha,String baseSha);
}
