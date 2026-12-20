CREATE TABLE board_forecast (
  board_id BIGINT NOT NULL,
  forecast_date DATE NOT NULL,
  weather VARCHAR(5) NOT NULL CHECK (weather IN ('RAIN', 'CLEAR')),
  PRIMARY KEY (board_id, forecast_date),
  FOREIGN KEY (board_id) REFERENCES board(board_id) ON DELETE CASCADE
);

CREATE TABLE itinerary (
  itinerary_id      BIGINT AUTO_INCREMENT PRIMARY KEY,
  candidate_set_id  BIGINT      NOT NULL,
  status            VARCHAR(10) NOT NULL,
  hard_score        BIGINT NOT NULL, medium_score BIGINT NOT NULL, soft_score BIGINT NOT NULL,
  approximate_travel BOOLEAN    NOT NULL DEFAULT FALSE,
  unverified_hours_json JSON    NULL,
  created_at        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (candidate_set_id) REFERENCES candidate_set(candidate_set_id) ON DELETE CASCADE
);

CREATE TABLE itinerary_day (
    itinerary_id BIGINT NOT NULL,
    day_no INT NOT NULL,
    visit_date DATE NOT NULL,
    return_travel_min INT NOT NULL,
    PRIMARY KEY (itinerary_id, day_no),
    FOREIGN KEY (itinerary_id) REFERENCES itinerary(itinerary_id) ON DELETE CASCADE
);

CREATE TABLE itinerary_stop (
  itinerary_id  BIGINT NOT NULL,
  day_no        INT    NOT NULL,
  seq           INT    NOT NULL,
  card_id       BIGINT NOT NULL,
  card_snapshot_json JSON NOT NULL,
  arrive_at     TIME   NOT NULL,
  depart_at     TIME   NOT NULL,
  travel_min    INT    NOT NULL,
  PRIMARY KEY (itinerary_id, day_no, seq),
  FOREIGN KEY (itinerary_id) REFERENCES itinerary(itinerary_id) ON DELETE CASCADE
);

CREATE TABLE itinerary_exclusion (
  itinerary_id   BIGINT      NOT NULL,
  card_id        BIGINT      NOT NULL,
  card_snapshot_json JSON    NOT NULL,
  reason_code    VARCHAR(20) NOT NULL,
  template_text  VARCHAR(200) NOT NULL,
  PRIMARY KEY (itinerary_id, card_id),
  FOREIGN KEY (itinerary_id) REFERENCES itinerary(itinerary_id) ON DELETE CASCADE
);
