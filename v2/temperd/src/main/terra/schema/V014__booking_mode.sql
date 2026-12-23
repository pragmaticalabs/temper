-- temper#576: whether a submit books what was learned (`on`) or what was asked (`shadow`, `off`). At most one row; no row reads as
-- `shadow`. `off_cause` is set only when the controller switched the mode off itself, until an admin sets a mode again.
CREATE TABLE booking_mode (
    id SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    mode TEXT NOT NULL CHECK (mode IN ('off', 'shadow', 'on')),
    set_at TIMESTAMPTZ NOT NULL,
    off_cause TEXT
);
-- The runs the switch-off counts: booked below asked, by their end.
CREATE INDEX tickets_below_asked_runs ON tickets (run_ended_at) WHERE run_below_asked;
