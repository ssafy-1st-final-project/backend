-- 기존 달러 기록과 배포 중인 이전 버전의 INSERT는 OPENAI로 유지한다.
ALTER TABLE ai_call_log ADD COLUMN provider VARCHAR(16) NOT NULL DEFAULT 'OPENAI';
ALTER TABLE ai_call_log ADD COLUMN est_cost_credits DECIMAL(16,6) NOT NULL DEFAULT 0;
