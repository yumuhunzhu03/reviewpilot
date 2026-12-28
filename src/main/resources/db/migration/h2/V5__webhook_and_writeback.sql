CREATE TABLE webhook_delivery (
    delivery_id VARCHAR(128) PRIMARY KEY,
    event VARCHAR(64) NOT NULL,
    action VARCHAR(64),
    job_id UUID,
    status VARCHAR(32) NOT NULL,
    error_message VARCHAR(1000),
    received_at TIMESTAMP WITH TIME ZONE NOT NULL
);

ALTER TABLE review_job ADD COLUMN writeback_status VARCHAR(32) NOT NULL DEFAULT 'NOT_REQUESTED';
ALTER TABLE review_job ADD COLUMN comment_url VARCHAR(512);
ALTER TABLE review_job ADD COLUMN comment_preview TEXT;
ALTER TABLE review_job ADD COLUMN writeback_error VARCHAR(1000);
ALTER TABLE review_job ADD COLUMN writeback_at TIMESTAMP WITH TIME ZONE;
