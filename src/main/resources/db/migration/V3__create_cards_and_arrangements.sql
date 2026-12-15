CREATE TABLE place (
    place_id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    source              VARCHAR(20)  NOT NULL DEFAULT 'TOURAPI',
    external_id         VARCHAR(30)  NOT NULL,
    name                VARCHAR(100) NOT NULL,
    address             VARCHAR(200) NULL,
    lcls_code           VARCHAR(20)  NULL,
    content_type_id     VARCHAR(5)   NULL,
    lat                 DECIMAL(9,6) NOT NULL,
    lng                 DECIMAL(9,6) NOT NULL,
    opening_hours_raw   TEXT         NULL,
    opening_hours_json  JSON         NULL,
    deactivated_at      DATETIME     NULL,
    UNIQUE (source, external_id)
);

CREATE TABLE card (
    card_id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    board_id          BIGINT       NOT NULL,
    author_member_id  BIGINT       NOT NULL,
    category          VARCHAR(10)  NOT NULL,
    name_desc         VARCHAR(500) NULL,
    image_path        VARCHAR(200) NULL,
    place_id          BIGINT       NULL,
    pos_x             INT          NOT NULL,
    pos_y             INT          NOT NULL,
    version           INT          NOT NULL DEFAULT 0,
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deactivated_at    DATETIME     NULL,
    FOREIGN KEY (board_id) REFERENCES board(board_id) ON DELETE CASCADE,
    FOREIGN KEY (author_member_id) REFERENCES member(member_id),
    FOREIGN KEY (place_id) REFERENCES place(place_id)
);

CREATE TABLE arrangement (
    arrangement_id  BIGINT AUTO_INCREMENT PRIMARY KEY,
    board_id        BIGINT       NOT NULL,
    axis            VARCHAR(10)  NOT NULL,
    requested_by    BIGINT       NOT NULL,
    mode            VARCHAR(10)  NOT NULL,
    model           VARCHAR(40)  NULL,
    prompt_hash     CHAR(64)     NULL,
    status          VARCHAR(10)  NOT NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (board_id) REFERENCES board(board_id) ON DELETE CASCADE
);

CREATE TABLE arrangement_item (
    arrangement_id  BIGINT       NOT NULL,
    card_id         BIGINT       NOT NULL,
    region_key      VARCHAR(20)  NOT NULL,
    region_origin   VARCHAR(12)  NOT NULL,
    region_span     VARCHAR(100) NULL,
    theme_key       VARCHAR(20)  NOT NULL,
    theme_origin    VARCHAR(12)  NOT NULL,
    theme_span      VARCHAR(100) NULL,
    from_x INT NOT NULL, from_y INT NOT NULL, to_x INT NOT NULL, to_y INT NOT NULL,
    card_version    INT          NOT NULL,
    skipped         BOOLEAN      NOT NULL DEFAULT FALSE,
    PRIMARY KEY (arrangement_id, card_id),
    FOREIGN KEY (arrangement_id) REFERENCES arrangement(arrangement_id) ON DELETE CASCADE
);

CREATE TABLE ai_call_log (
    call_id        BIGINT AUTO_INCREMENT PRIMARY KEY,
    purpose        VARCHAR(20)  NOT NULL,
    model          VARCHAR(40)  NOT NULL,
    prompt_file    VARCHAR(100) NOT NULL,
    prompt_hash    CHAR(64)     NOT NULL,
    input_tokens   INT NOT NULL, output_tokens INT NOT NULL,
    est_cost_usd   DECIMAL(10,6) NOT NULL,
    latency_ms     INT          NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    board_id       BIGINT       NULL,
    eval_run_id    VARCHAR(40)  NULL,
    trace_id       CHAR(32)     NULL,
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
