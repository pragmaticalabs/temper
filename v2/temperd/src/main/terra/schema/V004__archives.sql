-- C-S3-ARCHIVE (design 5.1: `PUT records/<id>` stores the record plus a bounded archive: log tail up to 2 MiB, test-report XML, up to
-- 16 MiB together). GUESS (every column; the design names the bounds and no table): one row per stored record, inserted by the same
-- transaction as the records row, so no record has a missing archive row and no refused upload leaves one. BYTEA, not TEXT: a log
-- tail may carry a NUL, which a TEXT column refuses; the bytes are the UTF-8 of the text the agent sent. An upload without an
-- archive stores two empty values.
CREATE TABLE archives (
    id TEXT PRIMARY KEY REFERENCES records (id),
    log_tail BYTEA NOT NULL,
    reports BYTEA NOT NULL
);
