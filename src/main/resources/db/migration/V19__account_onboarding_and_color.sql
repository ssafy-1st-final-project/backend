ALTER TABLE user_account DROP CONSTRAINT ck_user_account_identity;
ALTER TABLE user_account ADD CONSTRAINT ck_user_account_identity CHECK (
        (provider = 'LOCAL' AND login_id IS NOT NULL AND provider_user_id IS NULL
            AND ((deleted_at IS NULL AND password_hash IS NOT NULL)
                OR (deleted_at IS NOT NULL AND password_hash IS NULL)))
        OR (provider = 'KAKAO' AND login_id IS NULL AND password_hash IS NULL
            AND provider_user_id IS NOT NULL)
    );

ALTER TABLE user_account ADD COLUMN profile_color SMALLINT NOT NULL DEFAULT 0;
UPDATE user_account SET profile_color = FLOOR(RAND() * 6);
