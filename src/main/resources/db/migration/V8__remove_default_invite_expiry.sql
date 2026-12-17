ALTER TABLE board MODIFY COLUMN invite_expires_at DATETIME NULL DEFAULT NULL;

-- V7이 부여한 고정 만료 시각만 해제한다.
UPDATE board
SET invite_expires_at = NULL
WHERE invite_expires_at = created_at + INTERVAL '5' MINUTE;
