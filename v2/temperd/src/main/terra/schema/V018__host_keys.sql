-- V018: the builder keys. A row holds either a key or a pending one-time enrolment code, never both; only SHA-256 hashes are stored.
-- No foreign key to hosts: a code is issued before the builder's first poll creates its hosts row.
CREATE TABLE host_keys (
    host TEXT PRIMARY KEY,
    key_sha256 TEXT,
    code_sha256 TEXT,
    code_expires_at TIMESTAMPTZ,
    CONSTRAINT host_keys_key_or_code CHECK ((key_sha256 IS NULL) <> (code_sha256 IS NULL)),
    CONSTRAINT host_keys_code_expires CHECK ((code_sha256 IS NULL) = (code_expires_at IS NULL))
);
