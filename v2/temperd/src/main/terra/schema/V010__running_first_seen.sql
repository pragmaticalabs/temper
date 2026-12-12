-- #329 first-seen: a RUNNING row stored before `Running.since` existed has no `at` in its state_detail, so the controller's backstop (`Ticket.lapsed`) has no bound to count
-- from. This release is the controller's first sight of every such row: it stores the time of this migration as the row's `at`, in one statement, before temperd serves anything
-- (the migration runs once per database, at the first start of the release that carries it). From then on the row is bounded by that time + the run deadline + the seal grace,
-- whether or not its host ever polls again, and a restart does not move it. Rows written by this release carry `at` from the accept and are not touched; non-RUNNING rows have no `since`.
UPDATE tickets
   SET state_detail = jsonb_set(state_detail, '{at}', to_jsonb(to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')))
 WHERE state = 'RUNNING' AND state_detail->>'at' IS NULL;
