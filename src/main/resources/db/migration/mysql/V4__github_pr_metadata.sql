ALTER TABLE review_job ADD COLUMN repository_full_name VARCHAR(256);
ALTER TABLE review_job ADD COLUMN pull_request_number INT;
ALTER TABLE review_job ADD COLUMN pull_request_url VARCHAR(512);
ALTER TABLE review_job ADD COLUMN pull_request_title VARCHAR(512);
ALTER TABLE review_job ADD COLUMN head_sha VARCHAR(64);
ALTER TABLE review_job ADD COLUMN base_sha VARCHAR(64);

CREATE INDEX idx_review_job_pr_head
    ON review_job (repository_full_name, pull_request_number, head_sha);
