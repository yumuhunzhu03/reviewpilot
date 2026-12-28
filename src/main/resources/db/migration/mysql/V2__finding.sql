CREATE TABLE finding (
    id BINARY(16) PRIMARY KEY,
    job_id BINARY(16) NOT NULL,
    rule_id VARCHAR(64) NOT NULL,
    source VARCHAR(16) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    file_path VARCHAR(1024),
    line_number INT,
    title VARCHAR(255) NOT NULL,
    message VARCHAR(2000) NOT NULL,
    evidence VARCHAR(1000),
    suggestion VARCHAR(1000),
    created_at DATETIME(6) NOT NULL,
    KEY idx_finding_job_id (job_id),
    KEY idx_finding_job_severity (job_id, severity),
    CONSTRAINT fk_finding_job
        FOREIGN KEY (job_id) REFERENCES review_job(id) ON DELETE CASCADE
) ENGINE = InnoDB;
