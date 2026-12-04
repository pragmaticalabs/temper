-- RP-B (design 3.1 IB4, 5.1: `sealed[{id,hash}]` in the poll, `acks[ids]` in the answer, `PUT records`, the alarm `upload-refused`).
-- GUESS (every table and column; the design names the wire fields and the alarm, no table).
--
-- `sealed_statements`: what the agent stated, per (ticket, host, epoch), the FIRST hash kept. A `PUT records` is stored only when the hash
-- of its record is the one stated here. No FK to `tickets`: a statement about an id the controller does not hold is kept and never used.
CREATE TABLE sealed_statements (
    id TEXT NOT NULL,
    host TEXT NOT NULL,
    epoch BIGINT NOT NULL,
    hash TEXT NOT NULL,
    PRIMARY KEY (id, host, epoch)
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

-- `records.raw`: the record's exact bytes as stored. `body` is JSONB, which reorders keys and drops whitespace, so it cannot serve the
-- bytes the hash covers. The default keeps a row written before this migration readable (it has no bytes to serve).
ALTER TABLE records ADD COLUMN raw BYTEA NOT NULL DEFAULT ''::bytea;
