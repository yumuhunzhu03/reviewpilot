package com.yumu.reviewpilot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yumu.reviewpilot.domain.JobStatus;
import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.domain.SourceType;
import org.junit.jupiter.api.Test;

class ReviewJobStateTest {

    @Test
    void followsPendingRunningCompletedLifecycle() {
        ReviewJob job = new ReviewJob(SourceType.LOCAL_DIFF, "test", "hash", "diff");

        job.markRunning();
        job.markCompleted();

        assertThat(job.getStatus()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void rejectsInvalidTransition() {
        ReviewJob job = new ReviewJob(SourceType.LOCAL_DIFF, "test", "hash", "diff");

        assertThatThrownBy(job::markCompleted)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failedJobCanResetForRetry() {
        ReviewJob job = new ReviewJob(SourceType.LOCAL_DIFF, "test", "hash", "diff");
        job.markRunning();
        job.markFailed("boom");

        job.resetForRetry();

        assertThat(job.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(job.getErrorMessage()).isNull();
    }
}
