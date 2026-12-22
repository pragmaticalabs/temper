-- #538 (C-T538): an infra-caused ticket is re-booked once; the re-book is a new row linked to the original. `rebook_of` is set on the re-book (the original's id),
-- `rebooked_as` on the original; the partial unique index makes "once" a database guarantee under concurrent uploads of one record. `rebook_avoid` is the host the
-- original ran on (NULL for a seal the controller wrote, which keeps no host); `rebook_hard` excludes it (disk), otherwise it is only less preferred.
-- `rebook_final` marks a re-book that itself sealed with a re-bookable cause: final, and the alarm `rebook-exhausted(<original>,<id>)`. Existing rows read as no link.
ALTER TABLE tickets ADD COLUMN rebook_of TEXT;
ALTER TABLE tickets ADD COLUMN rebooked_as TEXT;
ALTER TABLE tickets ADD COLUMN rebook_avoid TEXT;
ALTER TABLE tickets ADD COLUMN rebook_hard BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE tickets ADD COLUMN rebook_final BOOLEAN NOT NULL DEFAULT FALSE;
CREATE UNIQUE INDEX tickets_rebooked_as ON tickets (rebooked_as) WHERE rebooked_as IS NOT NULL;
CREATE UNIQUE INDEX tickets_rebook_of ON tickets (rebook_of) WHERE rebook_of IS NOT NULL;
