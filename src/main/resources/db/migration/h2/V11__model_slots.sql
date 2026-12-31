CREATE TABLE llm_slot (
 slot_id INT PRIMARY KEY,
 owner VARCHAR(64),
 expires_at TIMESTAMP WITH TIME ZONE
);
INSERT INTO llm_slot(slot_id) VALUES(1),(2),(3),(4);
