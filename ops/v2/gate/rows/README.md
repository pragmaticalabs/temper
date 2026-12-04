# ops/v2/gate/rows

The gate's data files (`host-gates.rows`, `entry-points.rows`, `host-steps.rows`, `hosts.map`), md5-pinned by `RowsPinTest` and linted by `RowsLintTest`/`RowsJoinsTest` in `temper-dist`.

They are derived, never hand-edited: `python3 -I derive.py frozen-r13j .` writes them from `frozen-r13j/` (byte copies of the frozen design-v2-r13j rows) minus the ten rows the big-bang plan drops (bigbang-plan.md §1, C-BB-PLAN §5.3: `sockwatch-stop` `aether-terminate` `v1-closed-read` `controller-hosts-read` `v1-controller-restart` `kiln-stop` `temper-pg-recreate` `s3a-rollback` `temperd-stop` `unseed`). The derivation drops those blocks of `host-gates.rows`, the `step:` lines of `host-steps.rows` that run them, and one clause of `seed-host`'s prose that names `unseed`; `hosts.map` is `<block> <v2alias> <v2uid>` from `entry-points.rows`' `map:` lines. `RowsPinTest` pins the frozen copies and the output, runs the script and compares, and re-derives in Java a second way; the lint refuses any of the ten ids in any of the three rows files.

Path deviation (F9): the frozen design places these files in `ops/host-gates/` (host-gates.rows:24, design-v2-r13.md:2820); this repository keeps them in `ops/v2/gate/rows/`, next to G1's gate and G4's drift-read under `ops/v2/gate/`; no design change.
