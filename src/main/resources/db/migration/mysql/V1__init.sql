CREATE TABLE review_job (
    id BINARY(16) PRIMARY KEY,
    source_type VARCHAR(32) NOT NULL,
    source_ref VARCHAR(512),
    diff_hash VARCHAR(64) NOT NULL,
    diff_text TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    error_message VARCHAR(2000),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_review_job_diff_hash (diff_hash),
    KEY idx_review_job_status_created_at (status, created_at)
) ENGINE = InnoDB;

CREATE TABLE review_file (
    id BINARY(16) PRIMARY KEY,
    job_id BINARY(16) NOT NULL,
    old_path VARCHAR(1024),
    new_path VARCHAR(1024),
    change_type VARCHAR(32) NOT NULL,
    additions INT NOT NULL,
    deletions INT NOT NULL,
    hunk_count INT NOT NULL,
    is_binary BIT(1) NOT NULL DEFAULT 0,
    KEY idx_review_file_job_id (job_id),
    CONSTRAINT fk_review_file_job
        FOREIGN KEY (job_id) REFERENCES review_job(id) ON DELETE CASCADE
) ENGINE = InnoDB;
