-- Design 3.1: a refused `submit` writes `SEALED(REFUSED)`. GUESS (every column; the design names no table): one row per refused submit,
-- in a table of its own because a refused spec never became a `Spec` (every way into one makes the refusals), so the row has no
-- `tickets` shape, and a refusal can never be offered: the poll and the fleet read `tickets` only. `spec` is the raw spec as the CLI
-- wrote it, kept for the audit; `reason` is the wire spelling of the refusal reason.
CREATE TABLE refusals (
    id TEXT PRIMARY KEY,
    lane TEXT NOT NULL,
    spec JSONB NOT NULL,
    source TEXT NOT NULL,
    reason TEXT NOT NULL,
    refused_at TIMESTAMPTZ NOT NULL
);
