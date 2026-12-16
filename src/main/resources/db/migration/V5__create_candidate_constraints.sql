CREATE TABLE candidate_set (
    candidate_set_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    board_id BIGINT NOT NULL,
    created_by BIGINT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revision BIGINT NOT NULL DEFAULT 0,
    trace_id CHAR(32) NULL,
    span_id CHAR(16) NULL,
    FOREIGN KEY (board_id) REFERENCES board(board_id) ON DELETE CASCADE
);

CREATE TABLE candidate_item (
    candidate_set_id BIGINT NOT NULL,
    card_id BIGINT NOT NULL,
    PRIMARY KEY (candidate_set_id, card_id),
    FOREIGN KEY (candidate_set_id) REFERENCES candidate_set(candidate_set_id) ON DELETE CASCADE,
    CONSTRAINT fk_candidate_item_card FOREIGN KEY (card_id) REFERENCES card(card_id) ON DELETE RESTRICT
);

CREATE TABLE constraint_item (
    constraint_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    candidate_set_id BIGINT NOT NULL,
    card_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL,
    params_json JSON NOT NULL,
    source_span VARCHAR(100) NULL,
    origin VARCHAR(15) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT fk_constraint_item_candidate FOREIGN KEY (candidate_set_id, card_id)
        REFERENCES candidate_item(candidate_set_id, card_id) ON DELETE CASCADE
);
