-- 장부가 아직 비어 있을 때도 공급자별로 하나의 행을 잠글 수 있어야 한다.
CREATE TABLE ai_budget_lock (
    provider VARCHAR(16) PRIMARY KEY
);

INSERT INTO ai_budget_lock (provider) VALUES ('GMS'), ('OPENAI');
