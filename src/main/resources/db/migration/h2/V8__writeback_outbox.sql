CREATE TABLE writeback_outbox(
 job_key VARCHAR(36) PRIMARY KEY,
 state VARCHAR(20) NOT NULL,
 updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_writeback_queue ON writeback_outbox(state,updated_at);
