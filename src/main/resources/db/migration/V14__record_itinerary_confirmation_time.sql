-- 기존 확정본은 실제 확정 시각을 알 수 없어 NULL로 유지한다.
ALTER TABLE itinerary ADD COLUMN confirmed_at DATETIME(6) NULL;
