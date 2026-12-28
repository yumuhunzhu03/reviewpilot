CREATE TABLE review_job (
    id UUID PRIMARY KEY,
    source_type VARCHAR(32) NOT NULL,
    source_ref VARCHAR(512),
    diff_hash VARCHAR(64) NOT NULL UNIQUE,
    diff_text TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    error_message VARCHAR(2000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_review_job_status_created_at
    ON review_job (status, created_at DESC);

CREATE TABLE review_file (
    id UUID PRIMARY KEY,
    job_id UUID NOT NULL REFERENCES review_job(id) ON DELETE CASCADE,
    old_path VARCHAR(1024),
    new_path VARCHAR(1024),
    change_type VARCHAR(32) NOT NULL,
    additions INT NOT NULL,
    deletions INT NOT NULL,
    hunk_count INT NOT NULL,
    is_binary BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX idx_review_file_job_id
    ON review_file (job_id);
