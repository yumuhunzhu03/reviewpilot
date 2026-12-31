ALTER TABLE llm_call_log ADD COLUMN invalid_findings INT;
ALTER TABLE llm_call_log ADD COLUMN duplicate_findings INT;
ALTER TABLE llm_call_log ADD COLUMN capped_findings INT;
ALTER TABLE llm_call_log ADD COLUMN merge_dropped INT;
