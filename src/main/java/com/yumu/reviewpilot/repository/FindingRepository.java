package com.yumu.reviewpilot.repository;

import com.yumu.reviewpilot.domain.Finding;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FindingRepository extends JpaRepository<Finding, UUID> {

    List<Finding> findByJobId(UUID jobId);

    void deleteByJobId(UUID jobId);
}
