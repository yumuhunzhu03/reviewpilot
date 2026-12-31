
CREATE TABLE review_submit_lock (id INT PRIMARY KEY);
INSERT INTO review_submit_lock VALUES(1);
ALTER TABLE review_job ADD COLUMN lease_owner VARCHAR(64);
ALTER TABLE review_job ADD COLUMN lease_until DATETIME(6);
CREATE INDEX idx_review_job_recovery ON review_job(status,lease_until);
ALTER TABLE review_job MODIFY COLUMN diff_text MEDIUMTEXT NOT NULL;
ALTER TABLE review_job MODIFY COLUMN comment_preview MEDIUMTEXT;
