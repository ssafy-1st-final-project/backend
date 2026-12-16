ALTER TABLE candidate_set ADD COLUMN conditions_revision BIGINT NULL;
ALTER TABLE constraint_item ADD COLUMN retired_at DATETIME NULL;

-- V5에서는 해석 성공 시에만 추적 ID가 남았다. 기존 유효 상태를 한 번만 옮긴다.
UPDATE candidate_set SET conditions_revision = revision WHERE trace_id IS NOT NULL;
