CREATE TABLE travel_time_cache (
    origin_place_id BIGINT NOT NULL,
    dest_place_id   BIGINT NOT NULL,
    profile         VARCHAR(10) NOT NULL DEFAULT 'car',
    duration_sec    INT NOT NULL,
    fetched_at      DATETIME(6) NOT NULL,
    PRIMARY KEY (origin_place_id, dest_place_id, profile),
    CONSTRAINT fk_travel_time_cache_origin FOREIGN KEY (origin_place_id)
        REFERENCES place(place_id) ON DELETE RESTRICT,
    CONSTRAINT fk_travel_time_cache_dest FOREIGN KEY (dest_place_id)
        REFERENCES place(place_id) ON DELETE RESTRICT
);

-- 숙소 미지정 일정의 출발지와 복귀지도 장소 외래 키로 캐시에 기록한다.
INSERT INTO place (source, external_id, name, lat, lng)
VALUES ('SYSTEM', 'JEJU_AIRPORT', '제주국제공항 여객터미널', 33.506310, 126.492630);
