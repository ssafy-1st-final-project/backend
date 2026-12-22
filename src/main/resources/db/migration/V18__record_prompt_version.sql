-- 과거 호출의 프롬프트 버전이나 출처는 현재 라벨로 유추하지 않는다.
ALTER TABLE ai_call_log ADD COLUMN prompt_name VARCHAR(255) NULL;
ALTER TABLE ai_call_log ADD COLUMN prompt_version INT NULL;
ALTER TABLE ai_call_log ADD COLUMN prompt_source VARCHAR(24) NULL;
