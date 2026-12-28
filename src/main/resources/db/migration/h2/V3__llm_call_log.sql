CREATE TABLE llm_call_log (
    id UUID PRIMARY KEY,
    job_id UUID NOT NULL REFERENCES review_job(id) ON DELETE CASCADE,
    status VARCHAR(16) NOT NULL,
    model VARCHAR(128),
    prompt_version VARCHAR(32),
    prompt_tokens INT,
    completion_tokens INT,
    latency_ms BIGINT,
    attempts INT NOT NULL DEFAULT 0,
    dropped_findings INT NOT NULL DEFAULT 0,
    error_message VARCHAR(1000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_llm_call_log_job_id ON llm_call_log (job_id);
