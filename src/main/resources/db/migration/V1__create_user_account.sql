CREATE TABLE user_account (
    user_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    provider VARCHAR(10) NOT NULL,
    login_id VARCHAR(20),
    password_hash VARCHAR(100),
    provider_user_id VARCHAR(64),
    nickname VARCHAR(20) NOT NULL,
    onboarded BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_login_at DATETIME,
    deleted_at DATETIME,
    CONSTRAINT uk_user_account_login_id UNIQUE (login_id),
    CONSTRAINT uk_user_account_provider_id UNIQUE (provider, provider_user_id),
    CONSTRAINT ck_user_account_identity CHECK (
        (provider = 'LOCAL' AND login_id IS NOT NULL AND provider_user_id IS NULL
            AND onboarded = TRUE
            AND ((deleted_at IS NULL AND password_hash IS NOT NULL)
                OR (deleted_at IS NOT NULL AND password_hash IS NULL)))
        OR (provider = 'KAKAO' AND login_id IS NULL AND password_hash IS NULL
            AND provider_user_id IS NOT NULL)
    )
);
