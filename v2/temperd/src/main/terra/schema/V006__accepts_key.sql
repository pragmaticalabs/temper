-- S7 WP1 (G1): V001's `accepts` gains the verdict, the reviewer and the report, and becomes keyed: one row per (pr, sha), and the key is
-- the whole commit (40 lower-case hex), so an abbreviated or upper-case spelling can never be a second row. `detail` (import provenance)
-- stays. GUESS: the three columns are NOT NULL with no default, which assumes `accepts` is empty here (nothing writes it before this
-- slice, the 130-row import comes after); V001 is not edited.
ALTER TABLE accepts
    ADD COLUMN verdict TEXT NOT NULL,
    ADD COLUMN reviewer TEXT NOT NULL,
    ADD COLUMN report TEXT NOT NULL;

ALTER TABLE accepts
    ADD CONSTRAINT accepts_pr_sha_key UNIQUE (pr, sha),
    ADD CONSTRAINT accepts_pr_positive CHECK (pr > 0),
    ADD CONSTRAINT accepts_sha_full CHECK (sha ~ '^[0-9a-f]{40}$'),
    ADD CONSTRAINT accepts_verdict_known CHECK (verdict IN ('accept', 'reject'));
