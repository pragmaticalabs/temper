-- The Agents slice's poll (S3 lane s3-i). Both columns are GUESSES: design 5.1 says a revoked id "is written to the ticket's audit
-- column with the row state that caused it" and an answer carries `answer_seq`, and names no column for either.

-- Append-only text: one line per revocation, written by the poll that stated the revocation.
ALTER TABLE tickets ADD COLUMN audit TEXT NOT NULL DEFAULT '';

-- The count of answers given to the host; the answer carries the next number.
ALTER TABLE hosts ADD COLUMN answer_seq BIGINT NOT NULL DEFAULT 0;
