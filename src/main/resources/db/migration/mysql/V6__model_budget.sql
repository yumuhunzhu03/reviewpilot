CREATE TABLE llm_budget (
 id INT PRIMARY KEY,
 budget_day VARCHAR(10) NOT NULL,
 reserved_tokens BIGINT NOT NULL,
 attempts INT NOT NULL
);
INSERT INTO llm_budget(id, budget_day, reserved_tokens, attempts) VALUES(1, '', 0, 0);
CREATE TABLE llm_task_budget (
 scope_id VARCHAR(100) PRIMARY KEY,
 reserved_tokens BIGINT NOT NULL,
 attempts INT NOT NULL
);
