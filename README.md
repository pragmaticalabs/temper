# temper

temper is a lightweight, self-hosted CI for the pragmatica monorepo. This repository holds temper v2; v1 (controller, worker, kiln)
was removed from `main` and is archived on the branch `v1-archive`.

## Layout

| Path | What it holds |
|---|---|
| `v2/` | The v2 reactor (`v2/pom.xml`, groupId `org.pragmatica.temper.v2`): protocol, controller, agent, CLI, `temperd`, tests, `v2/ci` build scripts |
| `ops/v2/` | What a machine needs: `setup` (one file each for a controller and a builder), the release scripts and their data |
| `.github/workflows/ci.yml` | CI: the `v2`, `v2-ops` and `setup` jobs, and `ci-ok`, the check that needs them all |

## Build

Build from `v2/`, never the repository root: `mvn -f v2/pom.xml verify` (jbct gate included). `.mvn/maven.config` keeps the Maven
repository in `.m2-local`. CI builds Terra at the sha in `v2/ci/terra-pin` first (`v2/ci/terra-build.sh`).

## Command line

The v2 CLI (`temper`) offers build, mutate, exec, script, wait, show, log, cancel, queue, hosts, alarms and lane.

## Commit rule

A commit message is ONE line with a conventional prefix (`feat:`, `fix:`, `refactor:`, `chore:`, `docs:`, `test:`): no body, no trailers. `ops/dev/hooks/commit-msg` and `ops/dev/hooks/pre-push` enforce it.

## License

Apache License 2.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE). Copyright (c) 2026 Pragmatica Labs - Sergiy Yevtushenko.
