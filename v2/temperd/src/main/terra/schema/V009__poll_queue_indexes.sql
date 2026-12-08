-- C-QUEUE-CONVOY (v2), G-S4: a poll reads the head of the queue and the rows of its own host, never the whole table, so both reads are index
-- scans whose cost does not depend on how many tickets wait (or ever ran).
-- The order the walk keeps (AD4): priority descending, submit time, id; only `WAITING` rows are candidates.
CREATE INDEX tickets_waiting_order ON tickets (priority DESC, submitted_at, id) WHERE state = 'WAITING';
-- The rows a host holds open: `RUNNING` on it, `OFFERED` to it (the poll locks them) and every `OFFERED` row (the lapse of an offer to a silent host).
CREATE INDEX tickets_open_host ON tickets ((state_detail->>'host')) WHERE state IN ('RUNNING', 'OFFERED');
