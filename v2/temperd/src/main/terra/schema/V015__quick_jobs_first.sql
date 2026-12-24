-- The walk's order with quick jobs first below priority 5 (`WalkOrder`, `PollTransaction.WALK`): the index of V009 under its old name with the new key,
-- so both candidate reads of a poll stay index scans. The expression is the query's, word for word; the planner needs them equal.
-- It only compares jsonb with jsonb: no cast and no array function that a malformed spec could make fail, because a failing index expression
-- would refuse the row's insert. An older release reads its own order without this index and sorts the waiting rows instead.
DROP INDEX tickets_waiting_order;
CREATE INDEX tickets_waiting_order ON tickets (priority DESC,
    (CASE WHEN priority < 5 AND budget <= 6442450944 AND spec->'exclusive' = 'false'::jsonb
               AND jsonb_typeof(spec->'run_deadline_seconds') = 'number' AND spec->'run_deadline_seconds' <= '2700'::jsonb
               AND (spec->'kind' = '"mutate"'::jsonb
                    OR (spec->'kind' = '"build"'::jsonb AND spec->'tests' <> '[]'::jsonb AND spec->'its' = '[]'::jsonb))
          THEN 0 ELSE 1 END),
    submitted_at, id) WHERE state = 'WAITING';
