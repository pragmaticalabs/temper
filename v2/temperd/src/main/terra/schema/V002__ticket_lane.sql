-- GUESS: the lane that submitted a ticket (design 11.1 filters the list by `lane=` and the submit names `--lane L`); V001 has no column
-- for it. The default keeps a row written before this migration readable; every submit writes a non-empty lane.
ALTER TABLE tickets ADD COLUMN lane TEXT NOT NULL DEFAULT '';
CREATE INDEX tickets_lane ON tickets (lane);
CREATE INDEX tickets_submitted_at ON tickets (submitted_at);
