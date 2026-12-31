ALTER TABLE webhook_delivery ADD COLUMN body_hash VARCHAR(64);
ALTER TABLE webhook_delivery ADD COLUMN repository_name VARCHAR(256);
ALTER TABLE webhook_delivery ADD COLUMN pr_number INT;
ALTER TABLE webhook_delivery ADD COLUMN lease_owner VARCHAR(64);
ALTER TABLE webhook_delivery ADD COLUMN lease_until TIMESTAMP WITH TIME ZONE;
ALTER TABLE webhook_delivery ADD COLUMN attempts INT NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX uk_webhook_body ON webhook_delivery(body_hash);
CREATE INDEX idx_webhook_recovery ON webhook_delivery(status, lease_until);
