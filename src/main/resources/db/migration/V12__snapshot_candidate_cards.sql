ALTER TABLE candidate_item ADD COLUMN category VARCHAR(10) NULL;
ALTER TABLE candidate_item ADD COLUMN name_desc VARCHAR(500) NULL;
ALTER TABLE candidate_item ADD COLUMN place_id BIGINT NULL;
ALTER TABLE candidate_item ADD COLUMN place_name VARCHAR(100) NULL;

-- 기존 묶음에는 저장 당시의 카드 이력이 없으므로 이관 시점의 값을 한 번만 복사한다.
UPDATE candidate_item
SET category = (SELECT c.category FROM card c WHERE c.card_id = candidate_item.card_id),
    name_desc = (SELECT c.name_desc FROM card c WHERE c.card_id = candidate_item.card_id),
    place_id = (SELECT c.place_id FROM card c WHERE c.card_id = candidate_item.card_id),
    place_name = (SELECT p.name FROM card c JOIN place p ON p.place_id = c.place_id
                  WHERE c.card_id = candidate_item.card_id);

ALTER TABLE candidate_item MODIFY COLUMN category VARCHAR(10) NOT NULL;
-- 카드 ID는 묶음 안에서 조건과 일정을 연결하는 식별자로만 보존한다.
ALTER TABLE candidate_item DROP FOREIGN KEY fk_candidate_item_card;
