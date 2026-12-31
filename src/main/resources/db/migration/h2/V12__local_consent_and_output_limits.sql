ALTER TABLE review_job ADD COLUMN local_model_requested BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE review_job ADD COLUMN omitted_rule_findings INT NOT NULL DEFAULT 0;
ALTER TABLE review_job ADD COLUMN archived BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_review_job_archive ON review_job(archived,status);
