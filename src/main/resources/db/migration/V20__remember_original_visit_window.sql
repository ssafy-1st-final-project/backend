-- 첫 수정 전의 방문 시간대를 보존해 재해석 시 같은 구간의 제안만 걸러 낸다.
ALTER TABLE constraint_item ADD COLUMN original_window_json JSON NULL;
