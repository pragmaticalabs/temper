-- The walk's order with a head start of 60 minutes for quick jobs below priority 5 (`WalkOrder`, `PollTransaction.WALK`): the index of V009 under its old
-- name with the new key, so both candidate reads of a poll stay index scans. The expression is the query's, word for word; the planner needs them equal.
-- The time is read in UTC because `timestamptz - interval` depends on the session's zone and an index refuses it.
-- It only compares jsonb with jsonb: no cast and no array function that a malformed spec could make fail, because a failing index expression
-- would refuse the row's insert. An older release reads its own order without this index and sorts the waiting rows instead.
DROP INDEX tickets_waiting_order;
CREATE INDEX tickets_waiting_order ON tickets (priority DESC,
    ((submitted_at AT TIME ZONE 'UTC') -
     (CASE WHEN priority < 5 AND budget <= 6442450944 AND spec->'exclusive' = 'false'::jsonb
                AND jsonb_typeof(spec->'run_deadline_seconds') = 'number' AND spec->'run_deadline_seconds' <= '2700'::jsonb
                AND (spec->'kind' = '"mutate"'::jsonb
                     OR (spec->'kind' = '"build"'::jsonb AND spec->'tests' <> '[]'::jsonb AND spec->'its' = '[]'::jsonb))
           THEN interval '60 minutes' ELSE interval '0 minutes' END)),
    id) WHERE state = 'WAITING';
