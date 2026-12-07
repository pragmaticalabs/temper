-- RP-B (design 3.1 IB4, 5.1: `sealed[{id,hash}]` in the poll, `acks[ids]` in the answer, `PUT records`, the alarm `upload-refused`).
-- GUESS (every table and column; the design names the wire fields and the alarm, no table).
--
-- RP-B amended by C-LOGLANE (delta-log-laneclose v3 sec 1.1 and 5): the chain columns, each with one writer.
-- GUESS (every table and column; the design names the wire fields, the alarm and the columns, no table).
--
-- `tickets.sealed_hash`: H, the hash the agent's poll stated for the record it sealed. Written once by the poll (the lease holder's
-- statement while the ticket is RUNNING on that host and epoch); read by ingest and by every record read. The database holds no
-- SEALED-on-host state (the agent's seal is RUNNING here), so "NOT NULL from SEALED on host onwards" is checked for INGESTED.
ALTER TABLE tickets ADD COLUMN sealed_hash TEXT;
ALTER TABLE tickets ADD CONSTRAINT tickets_ingested_has_sealed_hash CHECK (state <> 'INGESTED' OR sealed_hash IS NOT NULL);

-- `sealed_hash_conflicts`: a later `sealed[]` of a ticket whose `sealed_hash` is set and differs. Nothing else is written; the alarm
-- `sealed-hash-conflict(<id>)` is open while the row exists (computed on read, like every alarm).
CREATE TABLE sealed_hash_conflicts (
    id TEXT PRIMARY KEY,
    host TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    hash TEXT NOT NULL,
    seen_at TIMESTAMPTZ NOT NULL
);

-- `upload_refusals`: the last refused `PUT records` of a ticket. The alarm `upload-refused(<id>)` is open while the row exists and the
-- ticket is not `INGESTED` (computed on read, like every alarm). `hash` is the hash of the record that was refused, `reason` the cause.
CREATE TABLE upload_refusals (
    id TEXT PRIMARY KEY,
    host TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    hash TEXT NOT NULL,
    reason TEXT NOT NULL,
    refused_at TIMESTAMPTZ NOT NULL
);

-- `records.raw`: the record's exact bytes as stored; the hash covers them. It is the only copy of the record: the JSONB `body` column of
-- V001 is dropped (C-LOGLANE v4 F9, Invariant R), so no verdict, no GET and no wait field has a second source. No default: a row
-- written before this migration has no bytes and is not silently given empty ones.
ALTER TABLE records ADD COLUMN raw BYTEA NOT NULL DEFAULT ''::bytea;
ALTER TABLE records ALTER COLUMN raw DROP DEFAULT;
ALTER TABLE records DROP COLUMN body;

-- The archive (an uncompressed tar of `log` and the report XML, named by `archive.sha256` of the record) is one `archives` row per
-- ingested ticket, keyed by the ticket id (C-LOGLANE v4 F8). It replaces V004's `log_tail` and `reports` columns, which carry no single
-- byte string that `archive.sha256` could cover (v2 is not in production: GUESS that no archives row needs carrying over). Retention
-- nulls one row's `tar` and sets `expired_at`; the row stays. `blobs` is unchanged and holds bundles only.
DROP TABLE archives;
CREATE TABLE archives (
    id TEXT PRIMARY KEY REFERENCES records (id),
    tar BYTEA,
    expired_at TIMESTAMPTZ,
    CONSTRAINT archives_tar_null_iff_expired CHECK ((tar IS NULL) = (expired_at IS NOT NULL))
);
