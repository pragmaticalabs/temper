#!/usr/bin/env bash
# The job's source phase (WP4; the step order is SourcePlan's, every step is traced to <out>/trace).
#   job.sh --phase prepare|run --ws DIR --out DIR --sha SHA(40 lowercase hex) --mirror DIR [--bundle FILE] --maven-args STR
#          [--runs N] [--bootstrap MODULES] [--pom-arg TOKEN]... [--mutate-budget BYTES --mutate-need BYTES [--mutate-under]] -- <mvn args>
#   job.sh ... --script -- <path in the workspace> <its args>
# Two phases, ONE verdict authority (lead, 2026-12-04): job.sh reports facts, SourceCheckReader alone decides. `prepare` fetches or
# unbundles, adds the worktree and writes the facts (<out>/source-head: the `git rev-parse HEAD` line; <out>/source-dirty: how many lines `git status --porcelain` printed; source-status: those lines) and exits
# 0 whatever they show; the agent reads them with SourceCheckReader and starts `run` only on `ok`. `run` is config-check, the effective-POM step (below), the mvn runs and
# the final status. The one rule job.sh keeps is its own refusal (repo-local-in-config, a job-level refusal the record carries): it is checked in `run`, because the unit
# the agent starts (C-S4H-WIRING) runs only `--phase run` in a workspace the agent prepared in Java; `prepare` is not called by it.
# The bootstrap pre-step (#379, ruling C-379; `--bootstrap a,b`, the spec's validated module list): before the effective-POM step and the runs, ONE `mvn -B install -DskipTests -pl <modules> -am` made here, never from a caller's words, with the
# same `-Dmaven.repo.local` and repo tail (`--maven-args`) as the main run, so a plugin only the reactor builds resolves from the job's own repo. Its output is <out>/bootstrap.log and its exit <out>/bootstrap-exit, apart from the runs' logs; a failure
# is exit 8 and the main run never starts. The selection, the effective-POM probe, the reports and the findings are the main run's alone: the launch marker is rewritten when the pre-step is done. It runs in the same unit, so the unit's deadline covers both.
# Exit: 0 done, 2 usage (incl. a --sha that is not 40 lowercase hex, before any git call), 3 refused (<out>/refused),
# 4 source failed (<out>/source-failed = fetch-failed; no such file when the workspace could not be entered, the script not read or script.log not written), 8 the bootstrap pre-step failed (<out>/bootstrap-exit, <out>/bootstrap.log), 7 toolchain missing (<out>/toolchain-missing names the commands), 6 a run's mvn exited non-zero (after every run and the final status are recorded; the
# unit's exit is read from the unit alone, so a failed run must not read as exited 0), 9 every mvn exited 0 but its log reports BUILD FAILURE or a FAILURE/SKIPPED reactor row (#404: -fn/-fae; <out>/maven-reported-failure says which); exit 6 also writes that file when the reactor log names FAILURE modules.
# No gate (CTO 2026-12-12): a job runs exactly the goals its ticket names; the repository's own CI is its gate, and a lane that wants `jbct:check` names it in its spec.
# The effective-POM step (C-S4H-GC-POM item 2): the agent never runs source-supplied code, so the `mvn help:effective-pom` the manifest is computed from runs here, in the confined unit, as ONE mvn call
# made of the `--pom-arg` tokens (the planner's step, ${ws} already replaced; the tokens carry their own repository, so the call has no MAVEN_ARGS of the spec). It writes the file named by its -Doutput=
# token, and its exit is <out>/pom-exit; a failing step does not stop the runs: the agent reads pom-exit and fails the manifest read (`manifest: effective-pom rc=<n>`), never an empty manifest.
# A MUTATE unit (C-MUTATE-WIRE; the flags are UnitArgv's, one pair for the `mutate` wire kind only): the run phase does the config-check, then writes the job file <out>/mutate-job.json (JobFile: the workspace, <out>/rows,
# the unit's cgroup directory read from TEMPER_PROC_CGROUP (default /proc/self/cgroup) under TEMPER_CGROUP_ROOT (default /sys/fs/cgroup), the budget and the driver's need, `pl` empty, argv `mvn -B <mvn args>`, the fixed definitions path
# .temper/mutants.json, <out>/mutate.log) and EXECS `temper-agent mutate <job.json>` (TEMPER_MUTATE_CMD overrides the command, `java -Xmx256m -jar <beside job.sh>/agent.jar mutate`; MARKED GUESS: -Xmx), so the unit's main process
# is the driver and its exit is the unit's. No effective-POM step and no mvn of its own: the driver runs every build, from its own cgroup, and its Gate owns the preflight. Exit 2 when the unit has no cgroup v2 path.
# A SCRIPT unit (#550; the flag is UnitArgv's, for the `script` wire kind only): after the preflight and the config-check the run phase runs the file `<path>` once, under the bash that runs this script, in the workspace, with the
# words after it as its arguments, unchanged; its output is <out>/script.log and its exit code is the job's. No effective-POM step, no bootstrap, no mvn of its own and no reports; MAVEN_ARGS is the job's own (`--maven-args`), so a mvn
# the script calls uses the job's repository. <out>/script.log exists exactly when the script was started: the exit codes below are then the script's own numbers, not these causes, and the agent decides by that file (`ReportFindings`).
# A child the script left in the background is not waited for: the unit's cgroup ends it (`KillMode=control-group`), at once after a non-zero exit, at the seal's stop of the unit after exit 0.
# Toolchain preflight (#330): every external command the run phase calls must resolve on the unit's PATH (the provisioner installed it, `Toolchain`/UnitArgv put it there) before any stage runs; one that does not ends the job with
# exit 7 and its name(s), one per line, in <out>/toolchain-missing: a named cause, never `mvn: command not found` buried in a log. The agent reads exit 7 as a failed job (rc 7), the file names the command.
# Output files: marker (the run's launch epoch in ns), trace, source-head, source-dirty, source-status, refused, pom-exit, pom.log, tree-changed (true|false), runs/<i>/exit, runs/<i>/reports/<ws path> (the reports of run i, kept before run i+1; the last run's stay in the workspace).
set -u
for v in $(compgen -e | grep '^GIT_'); do unset "$v"; done
phase= ws= out= sha= mirror= bundle= margs= runs=1 pom=() mbudget= mneed= munder=false bootstrap= script=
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
    --mutate-under) munder=true; shift;;
    --script) script=1; shift;;
    --) shift; break;;
    *) usage "unknown argument $1";;
  esac
done
[ -n "$ws" ] && [ -n "$out" ] && [ -n "$sha" ] && [ -n "$mirror" ] && [ -n "$margs" ] || usage "missing argument"
[[ $sha =~ ^[0-9a-f]{40}$ ]] || usage "--sha is not 40 lowercase hex"
if [ -n "$mbudget$mneed" ]; then [[ $mbudget =~ ^[0-9]+$ && $mneed =~ ^[0-9]+$ ]] || usage "--mutate-budget and --mutate-need are both whole numbers of bytes"; fi
mod='[A-Za-z0-9_][A-Za-z0-9_.-]*(/[A-Za-z0-9_][A-Za-z0-9_.-]*)*'
if [ -n "$bootstrap" ]; then [[ $bootstrap =~ ^$mod(,$mod)*$ && $bootstrap != *..* ]] || usage "--bootstrap is not a comma-separated list of relative module paths"; fi
[ -z "$script" ] || [ $# -gt 0 ] || usage "--script names no file"
case "$phase" in prepare|run) ;; *) usage "--phase is prepare or run";; esac
mkdir -p "$out"; [ "$phase" = run ] || : > "$out/trace"
# own_memory (#577), the run phase's EXIT trap: the unit's own memory figures, copied as the job's last act on every way out. A unit that exits 0 is "exited" and its cgroup is removed before ExecStopPost runs, which then sees a new empty one; ExecStopPost keeps what
# is here (cp -n) and covers a run killed before this act. A copy that failed under exit 0 is left empty (it reads as none, never 0); under another exit it is removed, so ExecStopPost, in the run's own cgroup, copies it. A mutate run execs the driver, which does the same.
own_memory() {
  local rc=$? proc=${TEMPER_PROC_CGROUP:-/proc/self/cgroup} root=${TEMPER_CGROUP_ROOT:-/sys/fs/cgroup} rel f to
  rel=$(sed -n 's/^0:://p' "$proc" 2> /dev/null | head -n 1)
  for f in events peak stat; do
    to=$out/own-memory.$f
    { [ -n "$rel" ] && cp "$root$rel/memory.$f" "$to" 2> /dev/null; } && continue
    if [ "$rc" = 0 ]; then : > "$to"; else rm -f "$to"; fi
  done
}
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
  printf '{"workspace":%s,"rows":%s,"cgroup":%s,"budget":%s,"driver_need":%s,"pl":"","argv":[%s],"mutants":".temper/mutants.json","log":%s,"under_booked":%s}\n' \
    "$(jstr "$ws")" "$(jstr "$out/rows")" "$(jstr "$root$rel")" "$mbudget" "$mneed" "$argv" "$(jstr "$out/mutate.log")" "$munder" > "$job"
  step mutate
  cd "$ws" || exit 4
  export MAVEN_ARGS=$margs
  if [ -n "${TEMPER_MUTATE_CMD:-}" ]; then
    # shellcheck disable=SC2086
    exec $TEMPER_MUTATE_CMD "$job"
  fi
  exec java -XX:+UseCompactObjectHeaders -Xmx256m -jar "$(cd "$(dirname "$0")" && pwd)/agent.jar" mutate "$job"
}
# script_run PATH ARGS...: run the file and end the job with its exit code (see the header). Whatever can fail before the script starts fails before script.log exists.
# The file is always named as ./PATH: a bare `+x` would be read by bash as its own option (and the script's `-c TEXT` as a command), a bare name could be looked up on PATH.
script_run() {
  local rc file=./$1
  shift
  step script
  cd "$ws" || exit 4
  [ -f "$file" ] && [ -r "$file" ] || exit 4
  : > "$out/script.log" || exit 4
  MAVEN_ARGS=$margs "$BASH" -- "$file" "$@" > "$out/script.log" 2>&1
  rc=$?
  tree_status
  exit "$rc"
}
# tree_status: whether the job changed a file git tracks or left one it does not ignore.
tree_status() {
  step status
  if [ -n "$(git -C "$ws" status --porcelain)" ]; then echo true; else echo false; fi > "$out/tree-changed"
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

rm -f "$out/pom-exit" "$out/script.log" "$out"/own-memory.*
trap own_memory EXIT
# The run's launch marker (C-V213-R1): the epoch in nanoseconds, as text, before anything of the run; the agent counts only reports written after it. runs/ always exists once the run phase began.
mkdir -p "$out/runs"; date +%s%N > "$out/marker"
missing=
for c in mvn java git sed grep find mv mkdir rm dirname date head tr cp; do command -v "$c" > /dev/null 2>&1 || missing="$missing$c"$'\n'; done
if [ -n "$missing" ]; then printf '%s' "$missing" > "$out/toolchain-missing"; echo "job.sh: toolchain missing: $(printf '%s' "$missing" | tr '\n' ' ')" >&2; exit 7; fi
step config-check
if [ -f "$ws/.mvn/maven.config" ] && grep -q 'maven\.repo\.local' "$ws/.mvn/maven.config"; then
  echo repo-local-in-config > "$out/refused"; exit 3
fi

[ -z "$script" ] || script_run "$@"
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

# maven_outer LOG OUTER: writes the outer build's tail to OUTER, CRs dropped (#404 F2/F3): from the LAST "Reactor Summary" line (a nested Maven's summary printed by a test comes earlier), the whole log when there is none (single module). Linear in the log (#477: the line is found by one grep and cut by one tail; the awk that appended every line to a buffer reset only at a summary line copied the buffer per line, quadratic on a 44 MB log). LC_ALL=C and grep -a: a log with a NUL or a byte that is no character still counts its lines.
maven_outer() {
  local from; from=$(LC_ALL=C grep -a -n -E '^\[[A-Z]+\] Reactor Summary' "$1" | tail -n 1 | cut -d: -f1)
  tail -n "+${from:-1}" "$1" | LC_ALL=C tr -d '\r' > "$2"
}
# maven_said OUTER: what Maven's own log says failed under an exit 0 (#404: -fn/-fae exit 0 over BUILD FAILURE with every module SKIPPED): the LAST build line, else a reactor row of the outer summary; empty when it reports neither. -B keeps both lines plain; Maven pads rows with 1+ dots.
maven_said() {
  local last; last=$(grep -E '^\[(INFO|ERROR)\] BUILD (SUCCESS|FAILURE)$' "$1" | tail -n 1)
  if [ "${last#* }" = 'BUILD FAILURE' ]; then echo "BUILD FAILURE"
  elif grep -Eq '^\[[A-Z]+\] .+ \.+ +(FAILURE|SKIPPED)( |$)' "$1"; then echo "a FAILURE or SKIPPED module"; fi
}
# maven_failed_modules OUTER: the names of the outer summary's reactor rows that say FAILURE, comma-separated (MARKED GUESS: read from the log's reactor summary, not from the findings' summary.modules, which holds only modules that wrote reports).
maven_failed_modules() { sed -n -E 's/^\[[A-Z]+\] (.+) \.+ +FAILURE( .*)?$/\1/p' "$1" | awk '!seen[$0]++' | paste -sd, - | sed 's/,/, /g'; }
# A resolution failure is no concern of this script: the agent reads it from the logs (MavenLog, #460), the one reader, and leads the cause with it.
i=1 failed=0 said= names=
while [ "$i" -le "$runs" ]; do
  step run; mkdir -p "$out/runs/$i"
  TEMPER_RUN_DIR="$out/runs/$i" mvn_in_ws "$@" > "$out/runs/$i/mvn.log" 2>&1
  rc=$?
  echo $rc > "$out/runs/$i/exit"
  [ "$rc" = 0 ] || failed=1
  # The outer tail is cut once per run for both readers, and only when one of them still has a question.
  if [ -z "$names" ] || { [ "$rc" = 0 ] && [ -z "$said" ]; }; then maven_outer "$out/runs/$i/mvn.log" "$out/runs/$i/mvn-outer.log"; fi
  [ -n "$names" ] || names=$(maven_failed_modules "$out/runs/$i/mvn-outer.log")
  if [ "$rc" = 0 ] && [ -z "$said" ]; then said=$(maven_said "$out/runs/$i/mvn-outer.log"); fi
  rm -f "$out/runs/$i/mvn-outer.log"
  [ "$i" -lt "$runs" ] && keep_reports "$i"
  i=$((i + 1))
done

tree_status
# A non-zero mvn (-fae and a plain failure exit 1) names its FAILURE modules the same way, so a known red reads without the log; none named, no file.
[ "$failed" = 0 ] || { [ -z "$names" ] || echo "Maven exited non-zero; FAILURE modules: $names" > "$out/maven-reported-failure"; exit 6; }
[ -z "$said" ] || { echo "Maven reported $said with exit 0 (--fail-never or --fail-at-end)${names:+; FAILURE modules: $names}" > "$out/maven-reported-failure"; exit 9; }
exit 0
