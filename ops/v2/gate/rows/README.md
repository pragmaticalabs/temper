# ops/v2/gate/rows

The gate's data files (`host-gates.rows`, `entry-points.rows`, `host-steps.rows`, `hosts.map`), md5-pinned by `RowsPinTest` and linted by `RowsLintTest`/`RowsJoinsTest` in `temper-dist`.

Path deviation (F9): the frozen design places these files in `ops/host-gates/` (host-gates.rows:24, design-v2-r13.md:2820); this repository keeps them in `ops/v2/gate/rows/`, next to G1's gate and G4's drift-read under `ops/v2/gate/`; no design change.
