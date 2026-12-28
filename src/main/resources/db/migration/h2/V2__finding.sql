CREATE TABLE finding (
    id UUID PRIMARY KEY,
    job_id UUID NOT NULL REFERENCES review_job(id) ON DELETE CASCADE,
    rule_id VARCHAR(64) NOT NULL,
    source VARCHAR(16) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    file_path VARCHAR(1024),
    line_number INT,
    title VARCHAR(255) NOT NULL,
    message VARCHAR(2000) NOT NULL,
    evidence VARCHAR(1000),
    suggestion VARCHAR(1000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_finding_job_id ON finding (job_id);
CREATE INDEX idx_finding_job_severity ON finding (job_id, severity);
