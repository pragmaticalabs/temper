-- Retention at the poll (D:1498, row T1: "retention runs at the first poll after each hour, guarded by a row"; RP-B round 1 F2).
-- GUESS (the table and its columns; the design names a guard row and no shape): one row, `id` = 1. `hour_start` is the clock hour whose
-- first poll ran retention; `runs` counts the runs. A poll takes the guard with one `INSERT ... ON CONFLICT DO UPDATE ... WHERE
-- hour_start < <this hour>`: the row is locked by the first writer, a concurrent poll waits for it and then sees the hour already taken
-- (0 rows changed), so exactly one poll per hour runs retention. The guard and the deletes share one transaction: a failed run leaves the
-- hour untaken and the next poll retries.
CREATE TABLE retention_runs (
    id INTEGER PRIMARY KEY CONSTRAINT retention_runs_one_row CHECK (id = 1),
    hour_start TIMESTAMPTZ NOT NULL,
    runs BIGINT NOT NULL
);
