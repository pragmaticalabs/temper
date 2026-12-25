-- O-1224: how far the bookings of a host may pass its H (`overbook_percent` of H) and how many jobs it then takes. Both NULL, as in every row from
-- before: the host is not overbooked. The two are one value, so a row has both or neither; the bounds are those of `Overbook` in the core.
ALTER TABLE hosts ADD COLUMN overbook_percent INTEGER;
ALTER TABLE hosts ADD COLUMN overbook_jobs INTEGER;
ALTER TABLE hosts ADD CONSTRAINT hosts_overbook_pair CHECK ((overbook_percent IS NULL) = (overbook_jobs IS NULL));
ALTER TABLE hosts ADD CONSTRAINT hosts_overbook_percent CHECK (overbook_percent BETWEEN 100 AND 175);
ALTER TABLE hosts ADD CONSTRAINT hosts_overbook_jobs CHECK (overbook_jobs BETWEEN 1 AND 12);
