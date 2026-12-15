CREATE TABLE board (
    board_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(100) NOT NULL,
    region VARCHAR(20) NOT NULL DEFAULT 'JEJU',
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    day_start TIME NOT NULL,
    day_end TIME NOT NULL,
    lodging_place_id BIGINT,
    invite_token CHAR(32) NOT NULL UNIQUE,
    created_by_user_id BIGINT,
    data_origin VARCHAR(20) NOT NULL DEFAULT 'REAL_USER',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_board_creator FOREIGN KEY (created_by_user_id)
        REFERENCES user_account(user_id) ON DELETE RESTRICT
);

CREATE TABLE member (
    member_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    board_id BIGINT NOT NULL,
    user_id BIGINT,
    alias VARCHAR(5) NOT NULL,
    is_creator BOOLEAN NOT NULL DEFAULT FALSE,
    joined_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_member_board_user UNIQUE (board_id, user_id),
    CONSTRAINT fk_member_board FOREIGN KEY (board_id) REFERENCES board(board_id) ON DELETE CASCADE,
    CONSTRAINT fk_member_user FOREIGN KEY (user_id) REFERENCES user_account(user_id)
);
