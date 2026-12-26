-- V017: the small slot (temper#624). Every column is nullable: old rows read as before, and the switch of a host is off until set.
-- No table is rewritten or scanned: a nullable column without a default changes the catalogue only.
ALTER TABLE tickets ADD COLUMN run_seconds BIGINT;
ALTER TABLE tickets ADD COLUMN slot_small BOOLEAN;
ALTER TABLE tickets ADD COLUMN slot_held_at TIMESTAMPTZ;
ALTER TABLE hosts ADD COLUMN small_slot BOOLEAN;
ALTER TABLE tickets ADD COLUMN slot_started_at TIMESTAMPTZ;
