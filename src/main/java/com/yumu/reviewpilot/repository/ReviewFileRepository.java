package com.yumu.reviewpilot.repository;

import com.yumu.reviewpilot.domain.ReviewFile;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReviewFileRepository extends JpaRepository<ReviewFile, UUID> {

    List<ReviewFile> findByJobIdOrderByNewPathAscOldPathAsc(UUID jobId);

    void deleteByJobId(UUID jobId);
}
