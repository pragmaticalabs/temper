-- #576: bookings learned from past runs. All columns are nullable: a row from before reads as having no learned booking and no run evidence.
-- `budget_learned` is what the submit computed for a build or mutate ticket, whether or not it was booked. The `run_*` columns and `shape_key` are written when
-- the run's record is ingested: `run_use` is NULL for a run that is no evidence, `run_complete` says the run did all its job does (only such a
-- run may set or lower a booking, and only such runs count for the last 20), `run_own_limit` says it hit
-- its own memory limit, `run_below_asked` that it was booked below what was asked. `run_asked` is what was asked (`budget` is what was booked), and
-- `run_sampled_max` the highest sampled use, NULL without a sample: both are for reading the shadow period by SQL.
ALTER TABLE tickets ADD COLUMN shape_key TEXT;
ALTER TABLE tickets ADD COLUMN budget_learned BIGINT;
ALTER TABLE tickets ADD COLUMN run_use BIGINT;
ALTER TABLE tickets ADD COLUMN run_complete BOOLEAN;
ALTER TABLE tickets ADD COLUMN run_own_limit BOOLEAN;
ALTER TABLE tickets ADD COLUMN run_below_asked BOOLEAN;
ALTER TABLE tickets ADD COLUMN run_ended_at TIMESTAMPTZ;
ALTER TABLE tickets ADD COLUMN run_asked BIGINT;
ALTER TABLE tickets ADD COLUMN run_sampled_max BIGINT;
-- "The last 20 runs of this shape". The key holds the whole argument list, so the index is on its hash (a btree entry is bounded in size).
CREATE INDEX tickets_shape_runs ON tickets (md5(shape_key), run_ended_at DESC) WHERE run_use IS NOT NULL;
