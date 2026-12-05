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

-- `records.raw`: the record's exact bytes as stored; the hash covers them. `body` (JSONB) is derived from `raw` and is an index only
-- (Invariant R): it reorders keys and drops whitespace, so no verdict, no GET and no wait field is read from it. No default: a row
-- written before this migration has no bytes and is not silently given empty ones.
ALTER TABLE records ADD COLUMN raw BYTEA NOT NULL DEFAULT ''::bytea;
ALTER TABLE records ALTER COLUMN raw DROP DEFAULT;

-- The archive (an uncompressed tar of `log` and the report XML, named by `archive.sha256` of the record) is one `blobs` row of kind
-- 'archive'; it replaces the `archives` table (log tail and reports as text), (v2 is not in production: GUESS that no archives row needs carrying over).
-- `content` is NULL only in an archive's tombstone (retention): the row stays with `deleted_at`, a bundle's row is deleted instead.
DROP TABLE archives;
ALTER TABLE blobs ADD COLUMN kind TEXT NOT NULL DEFAULT 'bundle' CHECK (kind IN ('archive', 'bundle'));
ALTER TABLE blobs ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE blobs ALTER COLUMN content DROP NOT NULL;
ALTER TABLE blobs ADD CONSTRAINT blobs_bytes_null_only_in_an_archive_tombstone
    CHECK ((content IS NOT NULL AND deleted_at IS NULL) OR (kind = 'archive' AND content IS NULL AND deleted_at IS NOT NULL));
