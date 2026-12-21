-- 기존 회원은 평가 권한을 자동으로 받지 않는다.
ALTER TABLE user_account ADD COLUMN developer BOOLEAN NOT NULL DEFAULT FALSE;
