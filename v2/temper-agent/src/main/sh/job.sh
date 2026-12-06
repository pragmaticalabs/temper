#!/usr/bin/env bash
# The job's source phase (WP4; the step order is SourcePlan's, every step is traced to <out>/trace).
#   job.sh --phase prepare|run --ws DIR --out DIR --sha SHA(40 lowercase hex) --mirror DIR [--bundle FILE] --maven-args STR
#          [--no-gate] [--runs N] [--gate-goals "G..."] [--pom-arg TOKEN]... -- <mvn args>
# Two phases, ONE verdict authority (lead, 2026-12-04): job.sh reports facts, SourceCheckReader alone decides. `prepare` fetches or
# unbundles, adds the worktree and writes the facts (<out>/source-head: the `git rev-parse HEAD` line; <out>/source-dirty: how many lines `git status --porcelain` printed; source-status: those lines) and exits
# 0 whatever they show; the agent reads them with SourceCheckReader and starts `run` only on `ok`. `run` is config-check, gate, the effective-POM step, the mvn runs and
# the effective-POM step (below), the final status. The one rule job.sh keeps is its own refusal (repo-local-in-config, a job-level refusal the record carries): it is checked in `run`, because the unit
# the agent starts (C-S4H-WIRING) runs only `--phase run` in a workspace the agent prepared in Java; `prepare` is not called by it.
# Exit: 0 done, 2 usage (incl. a --sha that is not 40 lowercase hex, before any git call), 3 refused (<out>/refused),
# 4 source failed (<out>/source-failed = fetch-failed), 5 gate failed, 6 a run's mvn exited non-zero (after every run and the final status are recorded; the
# unit's exit is read from the unit alone, so a failed run must not read as exited 0).
# The effective-POM step (C-S4H-GC-POM item 2): the agent never runs source-supplied code, so the `mvn help:effective-pom` the manifest is computed from runs here, in the confined unit, as ONE mvn call
# made of the `--pom-arg` tokens (the planner's step, ${ws} already replaced; the tokens carry their own repository, so the call has no MAVEN_ARGS of the spec). It writes the file named by its -Doutput=
# token, and its exit is <out>/pom-exit; a failing step does not stop the runs: the agent reads pom-exit and fails the manifest read (`manifest: effective-pom rc=<n>`), never an empty manifest.
# Output files: marker (the run's launch epoch in ns), trace, source-head, source-dirty, source-status, gate (ran|skipped|none), refused, pom-exit, pom.log, tree-changed (true|false), runs/<i>/exit, runs/<i>/reports/<ws path> (the reports of run i, kept before run i+1; the last run's stay in the workspace).
set -u
for v in $(compgen -e | grep '^GIT_'); do unset "$v"; done
phase= ws= out= sha= mirror= bundle= margs= gate=1 runs=1 pom=()
goals="license:check jbct:check compile"   # G4 (guess): the gate's goals, one mvn call; --gate-goals overrides
usage() { echo "job.sh: $1" >&2; exit 2; }
while [ $# -gt 0 ]; do
  case "$1" in
    --phase) phase=${2:?}; shift 2;;
    --ws) ws=${2:?}; shift 2;;
    --out) out=${2:?}; shift 2;;
    --sha) sha=${2:?}; shift 2;;
    --mirror) mirror=${2:?}; shift 2;;
    --bundle) bundle=${2:?}; shift 2;;
    --maven-args) margs=${2:?}; shift 2;;
    --runs) runs=${2:?}; shift 2;;
    --gate-goals) goals=${2:?}; shift 2;;
    --pom-arg) pom+=("${2:?}"); shift 2;;
    --no-gate) gate=0; shift;;
    --) shift; break;;
    *) usage "unknown argument $1";;
  esac
done
[ -n "$ws" ] && [ -n "$out" ] && [ -n "$sha" ] && [ -n "$mirror" ] && [ -n "$margs" ] || usage "missing argument"
[[ $sha =~ ^[0-9a-f]{40}$ ]] || usage "--sha is not 40 lowercase hex"
case "$phase" in prepare|run) ;; *) usage "--phase is prepare or run";; esac
mkdir -p "$out"; [ "$phase" = run ] || : > "$out/trace"
step() { echo "$1" >> "$out/trace"; }
source_failed() { echo fetch-failed > "$out/source-failed"; exit 4; }
mvn_in_ws() { ( cd "$ws" && MAVEN_ARGS=$margs mvn -B "$@" ); }
# keep_reports I: before run I+1 rewrites the report files, MOVE (mv keeps the mtime) run I's regular, marker-newer TEST-*.xml of target/{surefire,failsafe}-reports to <out>/runs/I/reports/<path in the ws>, so a failure of run I is not overwritten (C-V213-R1 item 3).
# The last run's reports stay in the workspace. The agent applies its own guards (regular, newer than the marker) to both places.
keep_reports() {
  ( cd "$ws" && find . \( -name .git -o -name .m2-local -o -name .home \) -prune -o -type f -name 'TEST-*.xml' -newer "$out/marker" \( -path '*/target/surefire-reports/*' -o -path '*/target/failsafe-reports/*' \) -print0 \
      | while IFS= read -r -d '' f; do mkdir -p "$out/runs/$1/reports/$(dirname "$f")" && mv "$f" "$out/runs/$1/reports/$f"; done )
}

if [ "$phase" = prepare ]; then
  if [ -n "$bundle" ]; then
    step unbundle; git -C "$mirror" bundle unbundle "$bundle" > /dev/null 2>&1 || source_failed
  else
    step fetch
    git -C "$mirror" cat-file -e "$sha^{commit}" 2> /dev/null || git -C "$mirror" fetch --quiet origin "$sha" > /dev/null 2>&1 || source_failed
  fi
  step worktree; git -C "$mirror" worktree add --detach "$ws" "$sha" > /dev/null 2>&1 || source_failed

  step verify
  head=$(git -C "$ws" rev-parse HEAD); porcelain=$(git -C "$ws" status --porcelain)
  echo "$head" > "$out/source-head"
  printf '%s\n' "$porcelain" > "$out/source-status"
  printf '%s\n' "$(printf '%s' "$porcelain" | grep -c .)" > "$out/source-dirty"
  exit 0
fi

rm -f "$out/pom-exit"
# The run's launch marker (C-V213-R1): the epoch in nanoseconds, as text, before anything of the run; the agent counts only reports written after it. runs/ always exists once the run phase began.
mkdir -p "$out/runs"; date +%s%N > "$out/marker"
step config-check
if [ -f "$ws/.mvn/maven.config" ] && grep -q 'maven\.repo\.local' "$ws/.mvn/maven.config"; then
  echo repo-local-in-config > "$out/refused"; exit 3
fi

if [ -z "$bundle" ]; then echo none > "$out/gate"
elif [ "$gate" = 0 ]; then echo skipped > "$out/gate"
else
  step gate; echo ran > "$out/gate"
  # shellcheck disable=SC2086
  mvn_in_ws $goals > "$out/gate.log" 2>&1 || exit 5
fi

if [ "${#pom[@]}" -gt 0 ]; then
  step pom
  for a in "${pom[@]}"; do case $a in -Doutput=*) mkdir -p "$(dirname "${a#-Doutput=}")"; rm -f "${a#-Doutput=}";; esac; done
  ( cd "$ws" && MAVEN_ARGS= mvn "${pom[@]}" ) > "$out/pom.log" 2>&1
  echo $? > "$out/pom-exit"
fi

i=1 failed=0
while [ "$i" -le "$runs" ]; do
  step run; mkdir -p "$out/runs/$i"
  TEMPER_RUN_DIR="$out/runs/$i" mvn_in_ws "$@" > "$out/runs/$i/mvn.log" 2>&1
  rc=$?
  echo $rc > "$out/runs/$i/exit"
  [ "$rc" = 0 ] || failed=1
  [ "$i" -lt "$runs" ] && keep_reports "$i"
  i=$((i + 1))
done

step status
if [ -n "$(git -C "$ws" status --porcelain)" ]; then echo true; else echo false; fi > "$out/tree-changed"
[ "$failed" = 0 ] || exit 6
exit 0
