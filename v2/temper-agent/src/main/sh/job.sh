#!/usr/bin/env bash
# The job's source phase (WP4; the step order is SourcePlan's, every step is traced to <out>/trace).
#   job.sh --phase prepare|run --ws DIR --out DIR --sha SHA(40 lowercase hex) --mirror DIR [--bundle FILE] --maven-args STR
#          [--runs N] [--bootstrap MODULES] [--pom-arg TOKEN]... [--mutate-budget BYTES --mutate-need BYTES] -- <mvn args>
# Two phases, ONE verdict authority (lead, 2026-12-04): job.sh reports facts, SourceCheckReader alone decides. `prepare` fetches or
# unbundles, adds the worktree and writes the facts (<out>/source-head: the `git rev-parse HEAD` line; <out>/source-dirty: how many lines `git status --porcelain` printed; source-status: those lines) and exits
# 0 whatever they show; the agent reads them with SourceCheckReader and starts `run` only on `ok`. `run` is config-check, the effective-POM step (below), the mvn runs and
# the final status. The one rule job.sh keeps is its own refusal (repo-local-in-config, a job-level refusal the record carries): it is checked in `run`, because the unit
# the agent starts (C-S4H-WIRING) runs only `--phase run` in a workspace the agent prepared in Java; `prepare` is not called by it.
# The bootstrap pre-step (#379, ruling C-379; `--bootstrap a,b`, the spec's validated module list): before the effective-POM step and the runs, ONE `mvn -B install -DskipTests -pl <modules> -am` made here, never from a caller's words, with the
# same `-Dmaven.repo.local` and repo tail (`--maven-args`) as the main run, so a plugin only the reactor builds resolves from the job's own repo. Its output is <out>/bootstrap.log and its exit <out>/bootstrap-exit, apart from the runs' logs; a failure
# is exit 8 and the main run never starts. The selection, the effective-POM probe, the reports and the findings are the main run's alone: the launch marker is rewritten when the pre-step is done. It runs in the same unit, so the unit's deadline covers both.
# Exit: 0 done, 2 usage (incl. a --sha that is not 40 lowercase hex, before any git call), 3 refused (<out>/refused),
# 4 source failed (<out>/source-failed = fetch-failed), 8 the bootstrap pre-step failed (<out>/bootstrap-exit, <out>/bootstrap.log), 7 toolchain missing (<out>/toolchain-missing names the commands), 6 a run's mvn exited non-zero (after every run and the final status are recorded; the
# unit's exit is read from the unit alone, so a failed run must not read as exited 0), 9 every mvn exited 0 but its log reports BUILD FAILURE or a FAILURE/SKIPPED reactor row (#404: -fn/-fae; <out>/maven-reported-failure says which); exit 6 also writes that file when the reactor log names FAILURE modules.
# No gate (CTO 2026-12-12): a job runs exactly the goals its ticket names; the repository's own CI is its gate, and a lane that wants `jbct:check` names it in its spec.
# The effective-POM step (C-S4H-GC-POM item 2): the agent never runs source-supplied code, so the `mvn help:effective-pom` the manifest is computed from runs here, in the confined unit, as ONE mvn call
# made of the `--pom-arg` tokens (the planner's step, ${ws} already replaced; the tokens carry their own repository, so the call has no MAVEN_ARGS of the spec). It writes the file named by its -Doutput=
# token, and its exit is <out>/pom-exit; a failing step does not stop the runs: the agent reads pom-exit and fails the manifest read (`manifest: effective-pom rc=<n>`), never an empty manifest.
# A MUTATE unit (C-MUTATE-WIRE; the flags are UnitArgv's, one pair for the `mutate` wire kind only): the run phase does the config-check, then writes the job file <out>/mutate-job.json (JobFile: the workspace, <out>/rows,
# the unit's cgroup directory read from TEMPER_PROC_CGROUP (default /proc/self/cgroup) under TEMPER_CGROUP_ROOT (default /sys/fs/cgroup), the budget and the driver's need, `pl` empty, argv `mvn -B <mvn args>`, the fixed definitions path
# .temper/mutants.json, <out>/mutate.log) and EXECS `temper-agent mutate <job.json>` (TEMPER_MUTATE_CMD overrides the command, `java -Xmx256m -jar <beside job.sh>/agent.jar mutate`; MARKED GUESS: -Xmx), so the unit's main process
# is the driver and its exit is the unit's. No effective-POM step and no mvn of its own: the driver runs every build, from its own cgroup, and its Gate owns the preflight. Exit 2 when the unit has no cgroup v2 path.
# Toolchain preflight (#330): every external command the run phase calls must resolve on the unit's PATH (the provisioner installed it, `Toolchain`/UnitArgv put it there) before any stage runs; one that does not ends the job with
# exit 7 and its name(s), one per line, in <out>/toolchain-missing: a named cause, never `mvn: command not found` buried in a log. The agent reads exit 7 as a failed job (rc 7), the file names the command.
# Output files: marker (the run's launch epoch in ns), trace, source-head, source-dirty, source-status, refused, pom-exit, pom.log, tree-changed (true|false), runs/<i>/exit, runs/<i>/reports/<ws path> (the reports of run i, kept before run i+1; the last run's stay in the workspace).
set -u
for v in $(compgen -e | grep '^GIT_'); do unset "$v"; done
phase= ws= out= sha= mirror= bundle= margs= runs=1 pom=() mbudget= mneed= bootstrap=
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
    --bootstrap) bootstrap=${2:?}; shift 2;;
    --pom-arg) pom+=("${2:?}"); shift 2;;
    --mutate-budget) mbudget=${2:?}; shift 2;;
    --mutate-need) mneed=${2:?}; shift 2;;
    --) shift; break;;
    *) usage "unknown argument $1";;
  esac
done
[ -n "$ws" ] && [ -n "$out" ] && [ -n "$sha" ] && [ -n "$mirror" ] && [ -n "$margs" ] || usage "missing argument"
[[ $sha =~ ^[0-9a-f]{40}$ ]] || usage "--sha is not 40 lowercase hex"
if [ -n "$mbudget$mneed" ]; then [[ $mbudget =~ ^[0-9]+$ && $mneed =~ ^[0-9]+$ ]] || usage "--mutate-budget and --mutate-need are both whole numbers of bytes"; fi
mod='[A-Za-z0-9_][A-Za-z0-9_.-]*(/[A-Za-z0-9_][A-Za-z0-9_.-]*)*'
if [ -n "$bootstrap" ]; then [[ $bootstrap =~ ^$mod(,$mod)*$ && $bootstrap != *..* ]] || usage "--bootstrap is not a comma-separated list of relative module paths"; fi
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
# jstr S: S as a JSON string (backslash, quote and the control characters a spec argument can hold).
jstr() { local s=$1; s=${s//\\/\\\\}; s=${s//\"/\\\"}; s=${s//$'\n'/\\n}; s=${s//$'\t'/\\t}; s=${s//$'\r'/\\r}; printf '"%s"' "$s"; }
# mutate_exec ARGS...: write the job file and become the driver (see the header).
mutate_exec() {
  local proc=${TEMPER_PROC_CGROUP:-/proc/self/cgroup} root=${TEMPER_CGROUP_ROOT:-/sys/fs/cgroup} rel job=$out/mutate-job.json argv a
  rel=$(sed -n 's/^0:://p' "$proc" 2> /dev/null | head -n 1)
  [ -n "$rel" ] || usage "mutate: no cgroup v2 path in $proc"
  argv="$(jstr mvn),$(jstr -B)"
  for a in "$@"; do argv="$argv,$(jstr "$a")"; done
  printf '{"workspace":%s,"rows":%s,"cgroup":%s,"budget":%s,"driver_need":%s,"pl":"","argv":[%s],"mutants":".temper/mutants.json","log":%s}\n' \
    "$(jstr "$ws")" "$(jstr "$out/rows")" "$(jstr "$root$rel")" "$mbudget" "$mneed" "$argv" "$(jstr "$out/mutate.log")" > "$job"
  step mutate
  cd "$ws" || exit 4
  export MAVEN_ARGS=$margs
  if [ -n "${TEMPER_MUTATE_CMD:-}" ]; then
    # shellcheck disable=SC2086
    exec $TEMPER_MUTATE_CMD "$job"
  fi
  exec java -XX:+UseCompactObjectHeaders -Xmx256m -jar "$(cd "$(dirname "$0")" && pwd)/agent.jar" mutate "$job"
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
missing=
for c in mvn java git sed grep find mv mkdir rm dirname date head tr; do command -v "$c" > /dev/null 2>&1 || missing="$missing$c"$'\n'; done
if [ -n "$missing" ]; then printf '%s' "$missing" > "$out/toolchain-missing"; echo "job.sh: toolchain missing: $(printf '%s' "$missing" | tr '\n' ' ')" >&2; exit 7; fi
step config-check
if [ -f "$ws/.mvn/maven.config" ] && grep -q 'maven\.repo\.local' "$ws/.mvn/maven.config"; then
  echo repo-local-in-config > "$out/refused"; exit 3
fi

[ -z "$mbudget" ] || mutate_exec "$@"

if [ -n "$bootstrap" ]; then
  step bootstrap
  mvn_in_ws install -DskipTests -pl "$bootstrap" -am > "$out/bootstrap.log" 2>&1
  brc=$?
  echo $brc > "$out/bootstrap-exit"
  [ "$brc" = 0 ] || exit 8
  date +%s%N > "$out/marker"
fi

if [ "${#pom[@]}" -gt 0 ]; then
  step pom
  for a in "${pom[@]}"; do case $a in -Doutput=*) mkdir -p "$(dirname "${a#-Doutput=}")"; rm -f "${a#-Doutput=}";; esac; done
  ( cd "$ws" && MAVEN_ARGS= mvn "${pom[@]}" ) > "$out/pom.log" 2>&1
  echo $? > "$out/pom-exit"
fi

# maven_outer LOG: the outer build's tail, CRs dropped (#404 F2/F3): from the LAST "Reactor Summary" line (a nested Maven's summary printed by a test comes earlier), the whole log when there is none (single module).
maven_outer() { tr -d '\r' < "$1" | awk '/^\[[A-Z]+\] Reactor Summary/ { buf = "" } { buf = buf $0 "\n" } END { printf "%s", buf }'; }
# maven_said LOG: what Maven's own log says failed under an exit 0 (#404: -fn/-fae exit 0 over BUILD FAILURE with every module SKIPPED): the LAST build line, else a reactor row of the outer summary; empty when it reports neither. -B keeps both lines plain; Maven pads rows with 1+ dots.
maven_said() {
  local outer last; outer=$(maven_outer "$1")
  last=$(grep -E '^\[(INFO|ERROR)\] BUILD (SUCCESS|FAILURE)$' <<< "$outer" | tail -n 1)
  if [ "${last#* }" = 'BUILD FAILURE' ]; then echo "BUILD FAILURE"
  elif grep -Eq '^\[[A-Z]+\] .+ \.+ +(FAILURE|SKIPPED)( |$)' <<< "$outer"; then echo "a FAILURE or SKIPPED module"; fi
}
# maven_failed_modules LOG: the names of the outer summary's reactor rows that say FAILURE, comma-separated (MARKED GUESS: read from the log's reactor summary, not from the findings' summary.modules, which holds only modules that wrote reports).
maven_failed_modules() { maven_outer "$1" | sed -n -E 's/^\[[A-Z]+\] (.+) \.+ +FAILURE( .*)?$/\1/p' | awk '!seen[$0]++' | paste -sd, - | sed 's/,/, /g'; }
# deps_unresolved LOG: #438 (C-438-1), (a mutate control's mutate.log scan is the follow-up PR): when the outer build's tail reports an unresolved dependency or plugin, `deps-unresolved; <first coordinate>; <served text>`, else nothing. The log cannot tell a missing host seed from a change naming an artifact that does not exist, so the text says both and never says infra.
deps_unresolved() {
  local hits coord; hits=$(maven_outer "$1" | grep -E 'could not be resolved|Could not find artifact')
  [ -n "$hits" ] || return 0
  coord=$(sed -n -E 's/.*Could not find artifact ([^ ]+).*/\1/p' <<< "$hits" | head -n 1)
  [ -n "$coord" ] || coord=$(sed -n -E 's/.*Plugin ([^ ]+) or one of its dependencies could not be resolved.*/\1/p' <<< "$hits" | head -n 1)
  [ -n "$coord" ] || coord=$(head -n 1 <<< "$hits" | sed -E 's/^ +//' | cut -c1-160)
  echo "deps-unresolved; $coord; artifact unresolved: missing host seed OR the change names an artifact that does not exist"
}
i=1 failed=0 said= names= deps=
while [ "$i" -le "$runs" ]; do
  step run; mkdir -p "$out/runs/$i"
  TEMPER_RUN_DIR="$out/runs/$i" mvn_in_ws "$@" > "$out/runs/$i/mvn.log" 2>&1
  rc=$?
  echo $rc > "$out/runs/$i/exit"
  [ "$rc" = 0 ] || failed=1
  [ -n "$names" ] || names=$(maven_failed_modules "$out/runs/$i/mvn.log")
  [ -n "$deps" ] || deps=$(deps_unresolved "$out/runs/$i/mvn.log")
  if [ "$rc" = 0 ] && [ -z "$said" ]; then said=$(maven_said "$out/runs/$i/mvn.log"); fi
  [ "$i" -lt "$runs" ] && keep_reports "$i"
  i=$((i + 1))
done

step status
if [ -n "$(git -C "$ws" status --porcelain)" ]; then echo true; else echo false; fi > "$out/tree-changed"
# A non-zero mvn (-fae and a plain failure exit 1) names its FAILURE modules the same way, so a known red reads without the log; none named, no file.
# A resolution failure in the log leads the sentence (#438): the cause row `deps-unresolved` matches the leading reason, the modules follow.
[ "$failed" = 0 ] || { [ -z "$names$deps" ] || echo "${deps:-Maven exited non-zero}${names:+; ${deps:+Maven exited non-zero; }FAILURE modules: $names}" > "$out/maven-reported-failure"; exit 6; }
[ -z "$said" ] || { echo "${deps:-Maven reported $said with exit 0 (--fail-never or --fail-at-end)}${names:+; FAILURE modules: $names}" > "$out/maven-reported-failure"; exit 9; }
exit 0
