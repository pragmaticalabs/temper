-- #553 slice 5: the parent lane of a submit, the lane that asked for a job sent under a group lane (`prove-<sha>`). It sets the job's priority, lists the job
-- and may cancel it. NULL for a submit without one, so every existing row reads as having none. `refusals` carries it too: a refused submit is served as a ticket.
ALTER TABLE tickets ADD COLUMN parent TEXT;
ALTER TABLE refusals ADD COLUMN parent TEXT;
-- The list of a lane reads `lane = ? OR parent = ?`: without this index the second side makes it read the whole table, which `tickets_lane` had avoided.
CREATE INDEX tickets_parent ON tickets (parent) WHERE parent IS NOT NULL;
