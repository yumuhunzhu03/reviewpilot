CREATE TABLE llm_call_log (
    id BINARY(16) PRIMARY KEY,
    job_id BINARY(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    model VARCHAR(128),
    prompt_version VARCHAR(32),
    prompt_tokens INT,
    completion_tokens INT,
    latency_ms BIGINT,
    attempts INT NOT NULL DEFAULT 0,
    dropped_findings INT NOT NULL DEFAULT 0,
    error_message VARCHAR(1000),
    created_at DATETIME(6) NOT NULL,
    KEY idx_llm_call_log_job_id (job_id),
    CONSTRAINT fk_llm_call_log_job
        FOREIGN KEY (job_id) REFERENCES review_job(id) ON DELETE CASCADE
) ENGINE = InnoDB;
