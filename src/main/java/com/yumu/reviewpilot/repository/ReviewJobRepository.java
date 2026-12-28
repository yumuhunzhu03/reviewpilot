package com.yumu.reviewpilot.repository;

import com.yumu.reviewpilot.domain.ReviewJob;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReviewJobRepository extends JpaRepository<ReviewJob, UUID> {

    Optional<ReviewJob> findByDiffHash(String diffHash);

    Optional<ReviewJob> findFirstByRepositoryFullNameAndPullRequestNumberAndHeadShaOrderByCreatedAtDesc(
            String repositoryFullName, Integer pullRequestNumber, String headSha);
}
