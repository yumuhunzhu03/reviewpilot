package com.yumu.reviewpilot.repository;

import com.yumu.reviewpilot.domain.LlmCallLog;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LlmCallLogRepository extends JpaRepository<LlmCallLog, UUID> {

    Optional<LlmCallLog> findFirstByJobIdOrderByCreatedAtDesc(UUID jobId);

    void deleteByJobId(UUID jobId);
}
