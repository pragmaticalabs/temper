# bb-queue-lib.sh -- shared by bb-build and bb-queue (2026-09-28). Sourced, not executed.
# Queue layout under $Q: waiting/<id>, running/<id>, done/<id> (key=value lines; the LAST value of a key wins),
# .lock (flock; every state change happens under it), launches (the LAUNCH LEDGER: what the queue started; the cap's input). A ticket's
# liveness is its waiter process, found by cmdline ("bb-build __run <id>"), or its live ledger entry.
# BB_TEST_* variables exist only so the mechanism can be tested in isolation; never set them for a real build.
# REPORT DIRECTORIES (#189), the ONE definition: the directories under <module>/target/ in which a build writes TEST-*.xml, as space-separated
# shell globs (every bb tool reads this line; BbReportDirsGateIT fails on any other spelling of these names under ops/bb). The first two are the
# surefire and failsafe plugins' (their reportsDirectory of an execution adds a suffix, e.g. -one-carrier), the third the bb-test launcher's (XML
# below it, per ticket and run). A tool that counts per plugin takes the entries named after the plugin; every other reader takes them all.
BB_REPORT_DIRS='surefire-reports* failsafe-reports* bb-test-reports'
# BB_LAUNCHER_REPORT_DIR (#189 F4): the launcher's own entry of that definition (the first one no plugin owns), for the two tools that write or read ONE launch's
# reports (bb-test, bb-build): <module>/target/$BB_LAUNCHER_REPORT_DIR/<ticket>/. Derived here, so its name is spelled once, in the line above.
BB_LAUNCHER_REPORT_DIR=; read -ra _a <<< "$BB_REPORT_DIRS"   # read -ra: split without expanding the globs against the caller's cwd
for _g in "${_a[@]}"; do [[ $_g == surefire-* || $_g == failsafe-* ]] || { BB_LAUNCHER_REPORT_DIR=$_g; break; }; done; unset _a _g
Q=${BB_TEST_QUEUE_ROOT:-$HOME/work/queue}
PRIO=${BB_TEST_PRIORITIES:-$HOME/work/priorities}
PAT=${BB_TEST_REACTOR_PATTERN:-[c]lassworlds.launcher.Launcher}
PGM=${BB_TEST_PORT_MODULES:-$HOME/work/port-group-modules}
PGS=${BB_TEST_PG_SLOTS_FILE:-$HOME/work/port-group-slots}   # number of concurrent ISOLATED port-group tickets (default 3)
# backfill starvation bound (2026-09-29, "backfill"): a ticket blocked by its own cap for this long stops all backfill
STARVE=${BB_STARVE_SECS:-1200}
# LOAD ADMISSION (2026-11-11, CTO ruling): a ticket is granted only while load5/cores < LOAD_MAX (in addition to its cap). Load
# from processes outside the queue must not block it forever: once the oldest grantable ticket has waited more than LOAD_STARVE
# seconds AND fewer than LOAD_STARVE_REACTORS queue launches (LEDGER) run, that ticket is granted regardless of load. Read by each waiter, so the
# values in force for a ticket are its enqueuer's environment.
LOAD_MAX=${BB_LOAD_MAX:-1.2}
LOAD_STARVE=${BB_LOAD_STARVE_SECS:-1200}
LOAD_STARVE_REACTORS=${BB_LOAD_STARVE_REACTORS:-2}
LOADAVG=${BB_TEST_LOADAVG:-/proc/loadavg}   # TEST ONLY: a file in /proc/loadavg format, read instead
# MEMORY FLOOR (issue #53, CTO ruling 2026-11-14): a ticket is granted only while MemAvailable >= mem_floor_gb GiB, because memory
# used outside the queue is invisible to the load gate (2026-11-13, cloudbb-4: hand-started TLC beside queued reactors, OOM kills).
# The floor is the per-host file $MEMFLOOR (one positive integer, read at every pick), else BB_MEM_FLOOR_GB, else 8. Default 8 GB:
# the largest single grant is one maven JVM (~2.4 GB) plus one surefire fork (~3.6 GB), about 6 GB, plus headroom; re-measure it
# if the fork heap changes. The load gate's starvation override never bypasses this floor while any reactor runs (see pick).
MEMFLOOR=${BB_TEST_MEM_FLOOR_FILE:-$HOME/work/mem-floor-gb}
MEMINFO=${BB_TEST_MEMINFO:-/proc/meminfo}   # TEST ONLY: a file in /proc/meminfo format, read instead
# OFF-QUEUE JVM HEADROOM (issue #56, 2026-11-18): MemAvailable misses heap a running JVM may still claim (three hand-started TLC JVMs at
# -Xmx 8+10+8G on 30G cloudbb-3; suite forks were then killed with 137). mem_held subtracts, for every java process that is neither a
# reactor ($PAT) nor a descendant of one (its surefire/failsafe forks), max(0, Xmx - RSS) from MemAvailable before the floor test. One
# ps pass per call. A java without -Xmx is skipped (its default max heap is not on the command line). RSS also counts non-heap memory,
# so the headroom is an underestimate, never an overestimate: only words before the main class or -jar are read as JVM options, so an application argument such as `-Xmx50g` after them never counts.
PSLIST=${BB_TEST_PS:-}   # TEST ONLY: a file of "pid ppid rss_kb args..." lines, read instead of ps
# QUEUE CLAIMS TO COME (issue #130, 2026-11-26): MemAvailable and the off-queue headroom still miss the growth of the QUEUE'S OWN launches:
# three grants in a row at "enough" MemAvailable each later grow by ~5 GB (maven JVM + surefire/failsafe fork) and the kernel kills a fork.
# INVARIANT: no grant leaves MemAvailable, minus the off-queue headroom, minus what the queue's live launches are still expected to claim,
# below the floor (CTO ruling 2026-11-27: no extra term for the grant itself; the floor is already sized for one grant, so the floor must be
# at least E, see mem_config_refusal). A launch's claim = max(0, E - RSS of its process tree), E = mem_claim_gb (a measured
# per-host constant, default 6 GB = the 2.4 + 3.6 GB the floor was sized on; file $MEMCLAIM, read at every pick; a file with no accepted line is logged once per value, see mem_claim_note; no production
# environment fallback, since pick runs with the enqueuer's environment and a submitter would lift the bound: the only environment input is
# BB_TEST_MEM_CLAIM_FILE, a test seam of the class of BB_TEST_MEMINFO and BB_TEST_PS, which nothing gates outside tests). The tree's RSS so far
# is read from the ps list; a tree at E claims nothing more, so memory it already holds is never counted twice (MemAvailable has it). WHERE
# THE BUILD RUNS: a launch's tree is its ledger pid's descendants PLUS, for an isolated ticket (iso=1: maven runs in docker container bb-<id>,
# whose processes hang off containerd-shim, not off the ledger pid), the descendants of that container's init pid (one `docker inspect`, 5 s
# bound by KILL, which a docker ignoring TERM cannot outlast, for all the isolated launches); a container that is gone, a docker that does not answer in time or a pid that is not a positive
# integer adds 0, so the claim is then E - tree (an over-claim, never an under-claim). A bb-hold
# ticket claims nothing (its containers are in MemAvailable). With no claiming launch alive the claims are 0 and #53's floor test alone
# decides; its starvation override stays as it was. A config with floor < E is REFUSED at pick only (mem_config_refusal): pick() grants nothing (no starvation override either) while it holds;
# a ticket submitted under it is queued and held, not refused at submit (bb-build is untouched). FAILURE MODES: a launch that outgrows E claims
# 0 while still growing (under-claim); containers a build starts itself (Testcontainers, siblings of bb-<id> on the host docker, not
# attributable to a ticket) sit outside both trees, are already in MemAvailable and still claim E - tree RSS (over-claim); RSS counts shared file pages (under-claim). Grants are serialised by the queue lock and the ledger line
# written in the grant's own lock hold (see LAUNCH LEDGER), so two waiters never spend the same headroom.
MEMCLAIM=${BB_TEST_MEM_CLAIM_FILE:-$HOME/work/mem-claim-gb}
VMSTAT=${BB_TEST_VMSTAT:-/proc/vmstat}   # TEST ONLY: a file in /proc/vmstat format, read instead
# HOST REACTOR CAP (issue #56, CTO request 2026-11-18): a ticket is granted only while live queue launches (LEDGER) < min(its own cap, host_cap).
# host_cap is the first line of 1..999 of the per-host file $MAXREACT (read at every pick), else 3 (the CTO's value for the 30G
# hosts). There is no environment fallback on purpose: pick runs with the ENQUEUER's environment, so an env value would let a submitter
# lift the host's bound. No override (load or memory starvation) passes it.
MAXREACT=${BB_TEST_MAX_REACTORS_FILE:-$HOME/work/max-reactors}
# TICKET LOG (2026-11-11): one TSV line per ticket as it moves to done/, written just before the move (see to_done, ticket_log).
TLOG=${BB_TEST_TICKET_LOG:-$HOME/work/bb-ticket-log.tsv}
# LIB_READONLY: set by bb-queue itself for `offq` (what bb-tickets calls), a reader that must not create a queue directory.
[ -n "${LIB_READONLY:-}" ] || mkdir -p "$Q/waiting" "$Q/running" "$Q/done"

# CLOSED-V2 (temper v2 stage S0A, the v1 refusal line): a host whose production queue root holds CLOSED-V2 (~/work/queue/CLOSED-V2) takes no v1 work.
# closed_v2 returns 0 and prints the refusal on stderr when the file exists (of any type: a directory closes too), 1 (silently) when it does not: inert
# while the file is absent. TWO roots are read, either one closes: the production root $HOME/work/queue, which no caller-set variable moves
# (BB_TEST_QUEUE_ROOT=alt used to make the check read alt and let a closed host enqueue there, fix round 1 F4), and $Q, so the tests can still drive a
# closed root of their own. HOME is the account's own (ssh sets it); a caller that can set HOME can also replace the tools, which this check does not claim to stop.
# Callers: bb-build and bb-hold, each right after `flock 8` and before anything is written to waiting/ (bb-build: before reap and before dedup can attach),
# which are the only two sites that create a ticket; bb-build under BB_QUEUE=0 (no ticket, no lock, still a build). The caller exits 77 (EX_NOPERM, S0A amend-3): rc 3 keeps only its v1 meanings (a duplicate holder, a queued ticket), so a consumer tells "closed" by the rc alone.
# Rollback is closed_v2_reopen (below); tickets already in waiting/ or running/ are untouched (the drain is how the host empties).
closed_v2() {
  local root
  for root in "$HOME/work/queue" "$Q"; do
    [ -e "$root/CLOSED-V2" ] || continue
    echo "refusing: closed for v2: use temper ($root/CLOSED-V2 exists; this host takes no v1 work, delete the file to reopen it)" >&2
    return 0
  done
  return 1
}

# closed_v2_close / closed_v2_reopen: the ONE operation that closes (and reopens) a host; the ITs and the hosts both call it (F3, CTO ruling 2026-11-30):
#   . ~/tools/bb-queue-lib.sh; closed_v2_close        # and closed_v2_reopen to undo it
# THE ENFORCER IS THE QUEUE ROOT'S OWN MODE, not a check inside a tool: closing writes the marker and then `chmod a-w waiting running`, so the kernel refuses the
# write of any ticket into either directory, whatever program, copy or name makes it (a pre-S0A bb-build or bb-hold, which know nothing of the marker, included:
# their ticket write fails, bb-build exits 1, bb-hold ends rc 9 with its argv not run). The S0A tools still refuse first, with rc 77 and the text.
# It is chmod and not removal on purpose: every source of the lib runs `mkdir -p waiting running done` (above), which would recreate a removed directory.
# The lockdown takes the queue lock (every ticket write holds it). A mode cannot tell a new entry from a move: a ticket in flight needs its own directory writable
# to move on (waiting -> running -> done). So waiting/ is locked as soon as it is EMPTY (the only door in: running/ is filled from it), running/ once both are
# empty; while waiting/ holds a ticket, nothing at the root refuses a new one (named limit, F3). Any directory left open returns 75 (EX_TEMPFAIL; also when the
# lock is busy): the marker is written, run it again.
# RETURN CODE 0 MEANS LOCKED (CTO ruling 2026-11-30, L1): closed_v2_close returns 0 only when, read back after the chmod, waiting/ and running/ both EXIST and
# carry no write bit for anyone (find -perm /222). Otherwise rc 76 (a distinct code: no ticket tool and no install script uses it; 75 stays "tickets in flight or
# lock busy: retry later"), the marker stays written and the message names the directories: the chmod failed, did nothing (a filesystem that ignores modes), was
# undone, or a directory is missing (the lib's `mkdir -p` at source time would remake it 775).
# Not covered: root (ignores modes), a caller that chmods the directories back, another queue root (BB_TEST_QUEUE_ROOT or HOME of a pre-S0A copy), and the
# BB_QUEUE=0 / bb-build-direct path, which writes nothing under the queue root.
# MODES ARE GIVEN BACK EXACTLY (CTO, amendment 1): the first close records each directory's mode (octal) in $Q/CLOSED-V2.modes, under the lock, before any chmod; a later close
# (the one after rc 75) never overwrites it; closed_v2_reopen restores each recorded mode (775 stays 775, an already read-only directory stays read-only) and removes the record.
# With no record (a marker made by hand or by an earlier version) the reopen falls back to `chmod u+w`.
closed_v2_close() {
  [ -e "$Q/CLOSED-V2" ] || : > "$Q/CLOSED-V2" || return 1
  (
    flock -w "${CLOSED_V2_LOCK_WAIT:-5}" 9 || { echo "closed_v2_close: marker written; the queue lock is busy, so waiting/ and running/ are not locked yet: run it again" >&2; exit 75; }
    local d w r bad
    if [ ! -e "$Q/CLOSED-V2.modes" ]; then          # the original modes, once: a later close finds the directories already (half) locked
      for d in waiting running; do if [ -d "$Q/$d" ]; then echo "$d $(stat -c %a "$Q/$d")"; fi; done > "$Q/CLOSED-V2.modes.tmp" && mv "$Q/CLOSED-V2.modes.tmp" "$Q/CLOSED-V2.modes" \
        || { echo "closed_v2_close: marker written; the original modes could not be recorded in $Q/CLOSED-V2.modes, so nothing is locked (rc 76)" >&2; exit 76; }
    fi
    w=$(find "$Q/waiting" -mindepth 1 -print -quit); r=$(find "$Q/running" -mindepth 1 -print -quit)
    [ -n "$w" ] || chmod a-w "$Q/waiting"            # nothing queued: no new entry can be told apart from a move, so lock the only door in
    [ -n "$w$r" ] || chmod a-w "$Q/running"          # running/ is filled only from waiting/; locked once both are empty
    if [ -n "$w$r" ]; then
      echo "closed_v2_close: marker written; tickets in flight (waiting: ${w:-empty}, running: ${r:-empty}), so only an empty directory is locked: run it again when both are empty" >&2
      exit 75
    fi
    bad=""                                           # the read-back: the enforcer of "rc 0 means locked"; the chmod's own status is not trusted
    for d in waiting running; do
      [ -d "$Q/$d" ] && [ -z "$(find "$Q/$d" -maxdepth 0 -perm /222)" ] || bad="$bad $d/"
    done
    [ -z "$bad" ] || { echo "closed_v2_close: marker written; read back after the chmod, not locked (missing or still writable):$bad under $Q (rc 76)" >&2; exit 76; }
  ) 9>> "$Q/.lock"
}
# closed_v2_reopen: undo it under the same lock: each directory gets back the mode recorded at close, BEFORE the marker goes, so no tool ever passes the check onto a locked directory.
closed_v2_reopen() {
  (
    flock -w 30 9 || exit 1
    local d m
    for d in waiting running; do
      m=$(sed -n "s/^$d //p" "$Q/CLOSED-V2.modes" 2>/dev/null | tail -1)
      case "$m" in
        [0-7][0-7][0-7]|[0-7][0-7][0-7][0-7]) chmod "$m" "$Q/$d" || exit 1;;
        *) chmod u+w "$Q/$d" || exit 1;;
      esac
    done
    rm -f "$Q/CLOSED-V2" "$Q/CLOSED-V2.modes"
  ) 9>> "$Q/.lock"
}

field() { sed -n "s/^$2=//p" "$1" 2>/dev/null | tail -1; }
# RUN IDENTITY (#80). Two runs granted in the same second share a `date +%s` start, so .bb/start cannot say whose run a checkout holds; bb-build
# writes the granted ticket's id to <co>/.bb/ticket (cleared at enqueue and by never_started). These two functions are the ONLY readers of it.
#   run_ticket <co>            prints the id in <co>/.bb/ticket; returns 1 (prints nothing) when the file is absent.
#   run_current <co> <ticket> [<started>]   is <ticket> the checkout's current run? THREE states, by return code:
#       0 current       .bb/ticket names <ticket>
#       1 not current   .bb/ticket names another run (a later build owns the checkout)
#       2 unknown       .bb/ticket is absent (deleted, or a run from before #80) and no <started> was given
#     With <started> (the ticket's started= second) an absent .bb/ticket is not unknown: it falls back to .bb/start equal to <started>
#     (0 or 1), the pre-#80 identity, for the caller whose wrong "not current" would be worse than a start-second guess.
#   Each caller states what 2 means for it at the call. bb-result (python) calls this through `bash -c '. bb-queue-lib.sh; run_current ...'`.
run_ticket() { [ -f "$1/.bb/ticket" ] || return 1; cat "$1/.bb/ticket"; }
run_current() {
  local cur
  if cur=$(run_ticket "$1"); then [ "$cur" = "$2" ]; return; fi
  [ $# -ge 3 ] || return 2
  [ "$(cat "$1/.bb/start" 2>/dev/null)" = "$3" ]
}
reactors() { pgrep -u "$USER" -fc "$PAT" || true; }
# PROCESS SNAPSHOT (O-1207-QUEUE2, C-QUEUE-CONVOY fix 2): reap reads the process table ONCE per lock hold, whatever the number of waiting
# tickets (it was one pgrep per ticket: ~3 s of lock hold at N=50, the lock held in every sample). reap declares PSNAP/PSNAP_ON `local`, so
# they are visible to waiter_alive/waiter_pids/co_reactor_alive only during that reap and gone when it returns (never a stale table, #90);
# outside reap PSNAP_ON is unset and each of the three reads the live table as before. PSNAP lines: "pid args" of this user's processes.
# A ps that fails leaves PSNAP_ON unset (the live pgrep path), so a failed read never makes every waiter look dead.
snap_take() { local s; if s=$(ps -u "$USER" -ww -o pid= -o args= 2> /dev/null); then PSNAP=$s; PSNAP_ON=1; fi; return 0; }
waiter_alive() {
  if [ -n "${PSNAP_ON-}" ]; then
    case "$PSNAP" in *"bb-build __run $1"|*"bb-build __run $1 "*|*"bb-build __run $1"$'\n'*) return 0;; esac; return 1
  fi
  pgrep -u "$USER" -f -- "bb-build __run $1( |\$)" > /dev/null
}
# co_reactor_alive <co>: a maven reactor is running with its cwd in <co> OR BELOW it (it outlives a kill -9 of its waiter).
# "Or below" (2026-11-09): a surefire/failsafe fork runs in a submodule directory, so an exact match missed a build whose
# classworlds launcher was gone but whose forks were not, and reap moved a still-running ticket (and freed its port group).
co_reactor_alive() { local p; for p in $(reactor_pids); do under "$(readlink "/proc/$p/cwd" 2>/dev/null)" "$1" && return 0; done; return 1; }
# under <dir> <co>: <dir> is <co> or a directory below it.
under() { [ -n "$1" ] && [ -n "$2" ] && case "$1" in "$2"|"$2"/*) return 0;; esac; return 1; }
# waiter_pids <id>: the exact PIDs of a ticket's waiter processes (bb-build __run <id>).
waiter_pids() {
  local l p
  if [ -z "${PSNAP_ON-}" ]; then pgrep -u "$USER" -f -- "bb-build __run $1( |\$)" || true; return 0; fi
  while IFS= read -r l; do case "$l" in *"bb-build __run $1"|*"bb-build __run $1 "*) read -r p _ <<< "$l"; echo "$p";; esac; done <<< "$PSNAP"
}
# reactor_pids: the PIDs of this user's processes whose command line matches $PAT (pgrep -f "$PAT"), from the reap snapshot when there is one.
reactor_pids() {
  local l p a
  if [ -z "${PSNAP_ON-}" ]; then pgrep -u "$USER" -f "$PAT" || true; return 0; fi
  while IFS= read -r l; do read -r p a <<< "$l"; [[ $a =~ $PAT ]] && echo "$p"; done <<< "$PSNAP"; return 0
}
# tree_of <pid>...: those PIDs plus all their descendants (this user's processes), one per line.
tree_of() {
  [ $# -gt 0 ] || return 0
  ps -u "$USER" -o pid= -o ppid= | awk -v roots="$*" '
    BEGIN { n = split(roots, r, " "); for (i = 1; i <= n; i++) keep[r[i]] = 1 }
    { par[$1] = $2 }
    END { do { grew = 0; for (k in par) if (!(k in keep) && (par[k] in keep)) { keep[k] = 1; grew = 1 } } while (grew)
          for (k in keep) if (k in par) print k }'
}
# cwd_below <co>: PIDs of this user's processes whose cwd is <co> or below (surefire forks live in submodules).
cwd_below() {
  local d; for d in /proc/[0-9]*; do
    under "$(readlink "$d/cwd" 2>/dev/null)" "$1" && echo "${d#/proc/}"
  done
}
# proc_live <pid>: the process exists and is not a zombie (a zombie whose parent never reaps it is already dead for our purposes).
proc_live() { local st; st=$(sed 's/^.*) //; s/ .*//' "/proc/$1/stat" 2>/dev/null) || return 1; [ -n "$st" ] && [ "$st" != Z ]; }
# pstart <pid>: the process start time (clock ticks since boot, /proc/<pid>/stat field 22; parsed after the LAST ")" because comm may
# hold spaces and parentheses). With proc_live it makes a PID an identity: a recycled PID has another start time.
pstart() { sed 's/^.*) //' "/proc/$1/stat" 2>/dev/null | cut -d' ' -f20; }
# pstart_now <pid>: pstart at signal time. BB_TEST_RESTART_PID=<pid> makes that one pid read as "reused" (the test seam for a recycled PID).
pstart_now() { if [ -n "${BB_TEST_RESTART_PID:-}" ] && [ "$1" = "$BB_TEST_RESTART_PID" ]; then echo reused; else pstart "$1"; fi; }
# LAUNCH LEDGER (CTO ruling 2026-11-19): the cap counts what the QUEUE launched, never a process pattern. At spawn, under the queue lock,
# the launcher (bb-build's waiter: its job subshell, for maven, bb-test's java and the netns path alike; bb-hold: its slot) records one
# line "<ticket> <pid> <start> <weight>" in $LEDGER (start = pstart; the file is rewritten whole under a temp name and renamed). An entry
# is LIVE while its pid runs (proc_live) with the recorded start time (pstart_now), so a recycled pid is never counted; dead entries are
# dropped at every write and by reap. weight is 1 for every launch: the field is kept open for design §4 (mates, BB_LOAD weighting),
# which is not built. reactors() (the $PAT count) is an observation for listings only, never an input to the cap or a grant.
LEDGER=$Q/launches
# ledger_live: the live entries, one "<ticket> <pid> <start> <weight>" line each (a malformed weight reads as 1).
ledger_live() {
  local id p s w; [ -f "$LEDGER" ] || return 0
  while read -r id p s w; do
    case "$p" in ''|*[!0-9]*) continue;; esac; [ -n "$s" ] || continue
    case "$w" in ''|*[!0-9]*) w=1;; esac
    proc_live "$p" && [ "$(pstart_now "$p")" = "$s" ] && echo "$id $p $s $w"
  done < "$LEDGER"; return 0
}
# ledger_count: the sum of the live entries' weights (the cap's only input).
ledger_count() { ledger_live | awk '{ n += $4 } END { print n + 0 }'; }
# ledger_has <ticket>: the ticket has a live entry.
ledger_has() { ledger_live | awk -v t="$1" '$1 == t { f = 1 } END { exit !f }'; }
# ledger_write [<line>]: (under lock) keep the live entries, append <line> if given, replace the file whole.
ledger_write() {
  local t=$LEDGER.new.$$
  { ledger_live; [ $# -eq 0 ] || echo "$1"; } > "$t" && mv -f "$t" "$LEDGER"
}
# ledger_add <ticket> <pid>: (under lock, right after the spawn) record the launch.
# BB_TEST_LEDGER_DELAY (TEST ONLY, seconds): sleep before the line is written, to hold open the window between grant and ledger line (BbMemClaimIT).
ledger_add() { local s; s=$(pstart "$2"); [ -n "$s" ] || return 0; [ -z "${BB_TEST_LEDGER_DELAY:-}" ] || sleep "$BB_TEST_LEDGER_DELAY"; ledger_write "$1 $2 $s 1"; }   # a launch already gone has nothing to count
# still_ours <pid:start:kind> <co>: the collected process is the same process (start time unchanged) and still qualifies: kind c (found by
# its cwd) needs the cwd still at or below <co>; kind w (waiter tree) and d (below a cwd process) are the same tree member as collected.
still_ours() {
  local p=${1%%:*} r=${1#*:} s k
  s=${r%%:*}; k=${r#*:}
  proc_live "$p" && [ "$(pstart_now "$p")" = "$s" ] || return 1
  [ "$k" != c ] || under "$(readlink "/proc/$p/cwd" 2>/dev/null)" "$2"
}
# kill_set <id> <co>: the processes to stop for a RUNNING ticket, one "pid:starttime:kind" per line: the waiter(s) and everything below
# them (w), every process whose cwd is the checkout or below (c) and everything below those (d). This shell, its ancestors and its
# descendants are never in it (the caller may stand inside the checkout). Never a pattern kill: identities are collected, then signalled.
# With a third argument `java`, of the c and d processes only those whose argv[0] is java: a driver, shell or editor whose cwd is the
# checkout is not in the set (the bound runner of bb-build, #116).
# With a fourth argument `<pid>:<start>` (the bound runner: its job subshell, #164) the `w` roots are that job's tree, never the waiter's: the waiter's other children
# (the command substitutions of its end read, its launch-fields read, its lock-hold reads) are the waiter's own work after the job's exit, and a signal to one of them
# empties the value the waiter then writes into its ticket (`oom_kill_end=` empty). A job pid whose start time changed (a recycled pid) is no root at all.
is_java() { local a=""; IFS= read -r -d '' a 2>/dev/null < "/proc/$1/cmdline" || true; case "$a" in java|*/java) ;; *) return 1;; esac; }
kill_set() {
  local self=$$ anc="" p wt cw roots; p=$$
  while [ -n "$p" ] && [ "$p" -gt 1 ]; do anc="$anc $p"; p=$(ps -o ppid= -p "$p" 2>/dev/null | tr -d ' '); done
  if [ -n "${4:-}" ]; then roots=""; p=${4%%:*}; if proc_live "$p" && [ "$(pstart_now "$p")" = "${4#*:}" ]; then roots=$p; fi; else roots=$(waiter_pids "$1"); fi
  wt=" $(tree_of $roots | tr '\n' ' ')"; cw=" $(cwd_below "$2" | tr '\n' ' ')"
  { tree_of $roots $(cwd_below "$2"); } | sort -un | grep -vxF -f <({ for p in $anc; do echo "$p"; done; tree_of $self; }) \
    | while read -r p; do
        proc_live "$p" || continue
        case "$wt" in *" $p "*) echo "$p:$(pstart "$p"):w";; *) [ "${3:-}" != java ] || is_java "$p" || continue; case "$cw" in *" $p "*) echo "$p:$(pstart "$p"):c";; *) echo "$p:$(pstart "$p"):d";; esac;; esac
      done || true
}
# stop_ticket_processes <id> <co> [java [<job pid>:<start>]]: TERM the kill set (the optional `java` is kill_set's), KILL what survives the grace, repeat (a dying parent can have spawned);
# succeed only when nothing that is still ours is left. Before EVERY signal the identity is re-checked (still_ours): a PID whose start
# time changed or that no longer qualifies is never signalled, and it is not a survivor either: our process is gone, the PID is someone
# else's now. Prints two lines on stdout: the PIDs it signalled, and "notours=<pids>" (identity changed, not signalled), space separated.
stop_ticket_processes() {
  local all="" no="" set e p round i left
  # An isolated ticket's container processes (tini, maven, forks) have their cwd in the checkout, so the kill set holds them and the
  # waiter tree together: all die in one round and the waiter never writes the container's 137 as the build's rc. The docker kill
  # comes AFTER, as a mop-up (2026-11-11: killing the container first let the waiter record rc=137 and cancel reported "too late").
  for round in 1 2 3; do
    set=$(kill_set "$1" "$2" "${3:-}" "${4:-}"); [ -n "$set" ] || break
    for e in $set; do
      if still_ours "$e" "$2"; then kill -TERM "${e%%:*}" 2>/dev/null; all="$all ${e%%:*}"
      elif proc_live "${e%%:*}"; then no="$no ${e%%:*}"; fi
    done
    for i in 1 2 3 4 5 6 7 8 9 10; do
      left=""; for e in $set; do still_ours "$e" "$2" && left="$left $e"; done
      [ -n "$left" ] || break; sleep 0.5
    done
    for e in $left; do still_ours "$e" "$2" && kill -KILL "${e%%:*}" 2>/dev/null; done
    sleep 0.2
  done
  timeout 20 docker kill "bb-$1" > /dev/null 2>&1 || true   # isolated ticket: the container (named bb-<id> by bb-netns-run), if still up
  printf '%s\n' "$(printf '%s\n' $all | sort -un | tr '\n' ' ' | sed 's/ $//')"
  printf 'notours=%s\n' "$(printf '%s\n' $no | sort -un | tr '\n' ' ' | sed 's/ $//')"
  for e in $(kill_set "$1" "$2" "${3:-}" "${4:-}"); do still_ours "$e" "$2" && return 1; done
  return 0
}

# prio <owner> <sha>: highest matching line of $PRIO. A key matches if it equals the owner exactly, or if it is
# 7-40 lowercase hex chars and a prefix of the SHA. No match (or no file) = 0.
prio() {
  awk -v o="$1" -v s="$2" '
    /^[[:space:]]*(#|$)/ { next }
    NF >= 2 && $2 ~ /^-?[0-9]+$/ {
      m = ($1 == o) || ($1 ~ /^[0-9a-f]+$/ && length($1) >= 7 && length($1) <= 40 && index(s, $1) == 1)
      if (m && (best == "" || $2 + 0 > best + 0)) best = $2
    }
    END { print (best == "" ? 0 : best) }' "$PRIO" 2>/dev/null || echo 0
}

# order: waiting ticket ids, grant order first (priority desc, then enqueue time asc; a mutant ticket's enqueue time is its order_at=, MUTANT
# TICKETS in bb-build's header, #116). This is the ONLY reader of order_at=: created= stays the true enqueue time, and created_s (hence
# pick's load-starvation override and the ticket log's wait_s) reads created= alone. No (or a non-numeric) order_at= means created=.
order() {
  local f
  for f in "$Q"/waiting/*; do
    [ -f "$f" ] || continue
    printf '%s %s %s\n' "$(prio "$(field "$f" owner)" "$(field "$f" sha)")" \
      "$(field "$f" order_at | grep -x '[0-9][0-9]*' || field "$f" created | grep -x '[0-9][0-9]*' || echo 0)" "${f##*/}"
  done | sort -k1,1nr -k2,2n -k3,3 | awk '{print $3}'
}

# Port group (2026-09-29, isolated slots 2026-11-11): tickets with group=1 bind FIXED test ports. Two classes:
#  - ISOLATED (iso=1, written by bb-build): the maven run executes in its own docker network namespace (bb-netns-run), so
#    identical fixed ports cannot collide; up to pg_slots() (file $PGS, default 3) of them run at once, each holding a slot
#    number (group_slot=K) from grant to the end of its maven.
#  - HOST (group=1 without iso=1: bb-hold containers, tickets of waiters started before 2026-11-11, BB_PG_ISOLATE=0): bind
#    the host's ports, so a host ticket runs only while NO group ticket of either class runs (the old exclusive rule), and a
#    waiting host ticket stops later isolated tickets from being granted, so it cannot starve.
# reap keeps a ticket in running/ while its waiter OR its maven reactor lives, so a kill -9 frees its slot exactly when its
# processes are gone. Tickets written before the group existed have no group= line and count as non-group.
pg_slots() { local n; n=$(sed -n 's/^[[:space:]]*\([1-9][0-9]*\)[[:space:]]*$/\1/p' "$PGS" 2>/dev/null | head -1); echo "${n:-3}"; }
# group_holder: running group tickets, "<id>[slot K|host]" space separated (empty = none).
group_holder() {
  local f s; for f in "$Q"/running/*; do
    [ -f "$f" ] && [ "$(field "$f" group)" = 1 ] || continue
    if [ "$(field "$f" iso)" = 1 ]; then s="slot $(field "$f" group_slot)"; else s=host; fi
    printf '%s[%s] ' "${f##*/}" "$s"
  done; return 0
}
# pg_free_slot: lowest slot number in 1..pg_slots not held by a running isolated ticket (0 if none).
pg_free_slot() {
  local n i used=" " f; n=$(pg_slots)
  for f in "$Q"/running/*; do [ -f "$f" ] && [ "$(field "$f" iso)" = 1 ] && used="$used$(field "$f" group_slot) "; done
  for i in $(seq "$n"); do case "$used" in *" $i "*) ;; *) echo "$i"; return 0;; esac; done
  echo 0
}
# mutant_waits (under lock): ids of the waiting mutant tickets (via=bb-mutate:*, MUTANT TICKETS in bb-build's header, #116) whose turn it is
# NOT: their owner has a mutant ticket in running/, or one in waiting/ with a smaller created= (tie: the smaller id). created=, never
# order_at=: by order_at= the older batch would win every turn. Read from the ticket files at each call, so at each grant test.
mutant_waits() {
  local f
  for f in "$Q"/running/* "$Q"/waiting/*; do
    [ -f "$f" ] || continue
    case "$(field "$f" via)" in bb-mutate:*) ;; *) continue;; esac
    case "$f" in
      "$Q"/running/*) printf '%s - %s\n' -1 "$(field "$f" owner)" ;;
      *) printf '%s %s %s\n' "$(field "$f" created | grep -x '[0-9][0-9]*' || echo 0)" "${f##*/}" "$(field "$f" owner)" ;;
    esac
  done | LC_ALL=C sort -k1,1n -k2,2 | awk 'seen[$3]++ { print $2 }'
}
# grantable (under lock, after reap): order, minus the mutant tickets whose turn it is not, minus the group tickets that may not start now.
# A mutant ticket left out here takes no part in pick: no blocked_since=, never the oldest of an override, no port-group drain.
grantable() {
  local id f n ni=0 ng=0 drain=0 waits; n=$(pg_slots); waits=" $(mutant_waits | tr '\n' ' ') "
  for f in "$Q"/running/*; do
    [ -f "$f" ] && [ "$(field "$f" group)" = 1 ] || continue
    ng=$((ng + 1)); [ "$(field "$f" iso)" = 1 ] && ni=$((ni + 1))
  done
  for id in $(order); do
    case "$waits" in *" $id "*) continue;; esac
    f=$Q/waiting/$id
    if [ "$(field "$f" group)" = 1 ]; then
      if [ "$(field "$f" iso)" = 1 ]; then
        [ "$drain" = 1 ] && continue
        [ "$ni" -ge "$n" ] && continue
      else
        drain=1
        [ "$ng" -gt 0 ] && continue
      fi
    fi
    echo "$id"
  done
}

# write_rc <bb dir> <rc>: the checkout's CONVENIENCE copy of a run's exit code (2026-11-12, bbrc1). Written whole under a temp name,
# made read-only (444) and renamed into place, so a poller never sees a half-written or writable file. An existing 444 file is
# replaced by rename/rm (directory permission), never by a `>` redirection, which a 444 file refuses. The VERDICT is the ticket's
# rc= line (the build process's exit status), not this file; see bb-wait and bb-temper wait/report.
write_rc() {
  local f=$1/rc t=$1/rc.new.$$
  printf '%s\n' "$2" > "$t" && chmod 444 "$t" && mv -f "$t" "$f"
}

# never_started <co> <rc> <reason>: make .bb describe a run that never reached maven, so pollers of .bb/rc wake
# and bb-report counts nothing (run.marker is touched, so no older XML is "newer than marker").
never_started() {
  local B=$1/.bb now; now=$(date +%s)
  mkdir -p "$B"; touch "$B/run.marker"; echo "$now" > "$B/start"; echo "$now" > "$B/end"; rm -f "$B/ticket"   # no run owns this rc (#80)
  echo "bb-build: maven never started: $3" > "$B/build.log"; rm -f "$B/queued"; write_rc "$B" "$2"
}

# abandon <waiting ticket file> <reason> (under lock): a waiting ticket that will never run goes to done/ as state=abandoned; its checkout,
# when .bb/queued still names the ticket, gets rc 9 (never_started), as for a cancel. Used by reap (waiter gone) and the waiter (driver gone).
abandon() {
  local id=${1##*/} co; co=$(field "$1" co)
  [ "$(cat "$co/.bb/queued" 2>/dev/null)" = "$id" ] && never_started "$co" 9 "ticket $id abandoned ($2)"
  printf 'state=abandoned\nended=%s\n' "$(date +%s)" >> "$1"; to_done "$1"
}
# driver_gone <ticket file>: 0 when the ticket names a driver (driver_pid= and driver_start=, MUTANT TICKETS in bb-build's header) and that
# process no longer exists: no such pid, a zombie, or the pid now has another start time (a recycled pid). 1 for a ticket without a
# driver, and for a stat that cannot be read (not evidence of a death; the next poll decides).
driver_gone() {
  local p s now; p=$(field "$1" driver_pid); s=$(field "$1" driver_start)
  [ -n "$p" ] && [ -n "$s" ] || return 1
  [ -e "/proc/$p/stat" ] || return 0
  now=$(pstart_now "$p"); [ -n "$now" ] || return 1
  [ "$now" = "$s" ] || return 0
  case "$(sed 's/^.*) //; s/ .*//' "/proc/$p/stat" 2>/dev/null)" in Z|X) return 0;; esac
  return 1
}
# start_ns <start>: epoch nanoseconds of a process start time (pstart's clock ticks since boot). Never later than the true start while the
# wall clock is not stepped: btime is whole seconds and the ticks are whole ticks, both floors.
start_ns() { echo $(( $(awk '$1 == "btime" { print $2 }' /proc/stat) * 1000000000 + $1 * (1000000000 / $(getconf CLK_TCK)) )); }
# mutate_driver <pid> <start>: 0 when <pid> runs with start time <start>, its command line is `python* [-opts] .../bb-mutate ...`, and it is an
# ANCESTOR of the calling bb-build (so naming someone else's running driver is refused).
mutate_driver() {
  local p=$PPID a=; local -a argv=()
  proc_live "$1" && [ "$(pstart "$1")" = "$2" ] || return 1
  mapfile -d '' -t argv 2>/dev/null < "/proc/$1/cmdline" || return 1
  case "${argv[0]-}" in python*|*/python*) ;; *) return 1;; esac
  for a in "${argv[@]:1}"; do case "$a" in -*) ;; *) break;; esac; done
  [ "${a##*/}" = bb-mutate ] || return 1
  while [ "${p:-0}" -gt 1 ]; do
    [ "$p" = "$1" ] && return 0
    p=$(sed 's/^.*) //' "/proc/$p/stat" 2>/dev/null | cut -d' ' -f2)
  done
  return 1
}

# reap (under lock): tickets whose waiter is gone, or (waiting) whose checkout directory is gone. Waiting -> abandoned (rc 9 written for the poller).
# Running -> orphaned (no rc, whatever .bb/rc holds). A running ticket whose waiter died but whose maven still runs in
# its checkout stays running (it still holds its reactor slot and, if group=1, the port group) until maven exits.
# Prints ONE line on stdout: the live launch count, which the caller passes to pick in the same lock hold (`r=$(reap); pick "$r" ..`).
reap() {
  local f id co p r PSNAP="" PSNAP_ON="" W=() R=()
  ledger_write
  # #88: the launch count pick uses in this lock hold, read BEFORE any running ticket is kept for a live launch. Read later, a launch
  # that exits between this reap keeping its ticket and pick's count would grant the next ticket and leave the kept one in running/ with
  # no waiter left to reap it. A process dead at this read stays dead, so pick never counts as gone a launch reap counted as live.
  # #90: printed, not a global: a global outlives its lock hold, so a pick without a reap there would read a stale count.
  r=$(ledger_count)
  # The ticket lists are taken BEFORE the one snapshot, so a ticket in a list has its waiter spawned no later than the snapshot (an enqueue
  # writes the ticket, then spawns the waiter): the snapshot is never older than the list it judges, as the per-ticket pgrep never was.
  W=("$Q"/waiting/*); R=("$Q"/running/*); snap_take
  for f in "${W[@]}"; do
    [ -f "$f" ] || continue; id=${f##*/}; co=$(field "$f" co)
    # checkout removed under a live waiter (bb-temper rm, a deleted tree): nothing can ever be built; stop the waiter by PID.
    # Not never_started: that would recreate the vanished directory.
    if [ -n "$co" ] && [ ! -d "$co" ]; then
      for p in $(waiter_pids "$id"); do kill -TERM "$p" 2>/dev/null; done
      printf 'state=abandoned\nended=%s\n' "$(date +%s)" >> "$f"; to_done "$f"; continue
    fi
    waiter_alive "$id" && continue
    abandon "$f" "waiter process gone"
  done
  for f in "${R[@]}"; do
    [ -f "$f" ] || continue; id=${f##*/}; waiter_alive "$id" && continue
    ledger_has "$id" && continue   # its launch still runs (the ledger, not a pattern, knows it)
    co=$(field "$f" co); co_reactor_alive "$co" && continue
    # No numeric rc here, ever: the ticket's rc= is the build's exit status taken by its waiter, and this waiter is dead. The checkout's
    # .bb/rc is a copy a lane can rewrite, so it is not a verdict source (2026-11-13, vt42 finding 1); bb-wait exits 70 on orphaned.
    printf 'state=orphaned\nended=%s\n' "$(date +%s)" >> "$f"
    to_done "$f"
  done
  echo "$r"
}

# pick <reap count> [<caller id>] (under lock, after reap; <reap count> is what reap printed in THIS lock hold; caller defaults to the
# global $ID of bb-build/bb-hold): the ONE waiting ticket to grant now, or nothing. A missing or non-numeric count grants nothing (#90:
# fail closed; a count from no reap, or from another lock hold, is the #88 leak). BACKFILL (2026-09-29): walk the
# grantable order (priority desc, FIFO; port-group tickets already filtered while the group is held) and grant the
# first ticket whose OWN cap (bounded by the HOST CAP, issue #56) is satisfied, so a head that cannot start (e.g. BB_MAX_REACTORS=1 waiting for an empty
# host) no longer blocks everything behind it. STARVATION BOUND: each ticket skipped for its cap gets blocked_since=
# (first time only); once any skipped ticket has been blocked for STARVE seconds, nothing behind it is granted, so the
# host drains and it runs.
pick() {
  local r=${1-} me=${2-${ID-}} id f c hc bs now lh mh cand="" oldest="" ocr=0 cr; now=$(date +%s)   # r: live queue launches (LEDGER), as reap counted them in this lock hold (#88)
  case "$r" in ''|*[!0-9]*) echo "pick: refused: no reap count from this lock hold (got '$r'), nothing granted (#90)" >&2; return 0;; esac
  mem_claim_note   # a claim file that is unusable is logged once per value (mem_claim_note); E is 6 meanwhile
  [ -z "$(mem_config_refusal)" ] || return 0   # a refused memory config grants nothing, whatever has waited (mem_config_refusal)
  hc=$(host_cap)
  for id in $(grantable); do
    f=$Q/waiting/$id; c=$(field "$f" cap); case "$c" in ''|*[!0-9]*) c=3;; esac; [ "$c" -le "$hc" ] || c=$hc
    cr=$(created_s "$f"); if [ -z "$oldest" ] || [ "$cr" -lt "$ocr" ]; then oldest=$id; ocr=$cr; fi
    [ -z "$cand" ] || continue
    [ "$r" -lt "$c" ] && { cand=$id; continue; }
    bs=$(field "$f" blocked_since); case "$bs" in ''|*[!0-9]*) bs=$now; echo "blocked_since=$now" >> "$f";; esac
    [ $((now - bs)) -ge "$STARVE" ] && return 0
  done
  [ -n "$cand" ] || return 0
  lh=$(load_held); mh=$(mem_held)
  [ -z "$lh" ] && [ -z "$mh" ] && { [ "$me" != "$cand" ] || grant_record "$Q/waiting/$cand"; echo "$cand"; return 0; }
  # A GATE is held. Starvation bound: the OLDEST grantable ticket goes once it has waited > LOAD_STARVE s and its own cap allows a
  # start, provided every held gate may be overridden: the LOAD GATE while fewer than LOAD_STARVE_REACTORS launches run, the MEMORY
  # FLOOR only while NO ticket of any kind runs (no reactor, and nothing in running/: a bb-hold's containers hold memory without a
  # launcher; granting into low memory beside either reproduces the OOM; with nothing running, an outside job must not wedge the
  # queue). Each override is recorded on the ticket (load_override=, mem_override=), once, by the oldest ticket's own waiter.
  [ $((now - ocr)) -gt "$LOAD_STARVE" ] || return 0
  [ -z "$lh" ] || [ "$r" -lt "$LOAD_STARVE_REACTORS" ] || return 0
  [ -z "$mh" ] || { [ "$r" -eq 0 ] && [ -z "$(ls "$Q/running" 2>/dev/null)" ]; } || return 0
  # The HOST CAP needs no check here: a candidate exists only while launches < min(its cap, host cap), so r < host cap already holds.
  f=$Q/waiting/$oldest; c=$(field "$f" cap); case "$c" in ''|*[!0-9]*) c=3;; esac
  [ "$r" -lt "$c" ] || return 0
  if [ "$me" = "$oldest" ]; then   # record once: only the oldest's own waiter writes it, not every waiter that polls
    [ -z "$lh" ] || echo "load_override=$now waited=$((now - ocr))s launches=$r $lh" >> "$f"
    [ -z "$mh" ] || echo "mem_override=$now waited=$((now - ocr))s launches=$r $(mem_available_gb) $mh" >> "$f"
    grant_record "$f"
  fi
  echo "$oldest"
  return 0
}
# created_s <ticket>: enqueue time in epoch seconds (created= is nanoseconds); 0 if unreadable.
created_s() { local c; c=$(field "$1" created); case "$c" in ''|*[!0-9]*) echo 0;; *) echo $((c / 1000000000));; esac; }
# load_held: nothing when load5/cores < LOAD_MAX, else the reason ("held: load 1.60/core (ceiling 1.2; load5 25.6, 16 cores)").
# An unreadable or malformed load source never holds the queue.
load_held() {
  local cores; cores=$(nproc 2>/dev/null); case "$cores" in ''|*[!0-9]*|0) cores=1;; esac
  awk -v c="$cores" -v m="$LOAD_MAX" 'NR == 1 { if ($2 ~ /^[0-9]+(\.[0-9]+)?$/ && $2 / c >= m + 0) printf "held: load %.2f/core (ceiling %s; load5 %s, %d cores)\n", $2 / c, m, $2, c; exit }' "$LOADAVG" 2>/dev/null || true
}
# mem_floor_gb: the memory floor in GiB: the first line of $MEMFLOOR that is a positive integer (others are skipped), else BB_MEM_FLOOR_GB if it is one, else 8.
mem_floor_gb() {
  local n; n=$(sed -n 's/^[[:space:]]*\([1-9][0-9]*\)[[:space:]]*$/\1/p' "$MEMFLOOR" 2>/dev/null | head -1)
  [ -n "$n" ] || case "${BB_MEM_FLOOR_GB:-}" in ''|0*|*[!0-9]*) ;; *) n=$BB_MEM_FLOOR_GB;; esac
  echo "${n:-8}"
}
# host_cap: the first line of $MAXREACT that is an integer of 1..999 (others are skipped, so 0, 1000 and 99999999999999999999 are malformed:
# an INT64-overflowing value would make every `[ -lt ]` fail and wedge the queue), else 3.
host_cap() {
  local n; n=$(sed -n 's/^[[:space:]]*\([1-9][0-9]\{0,2\}\)[[:space:]]*$/\1/p' "$MAXREACT" 2>/dev/null | head -1)
  echo "${n:-3}"
}
# ps_list: "pid ppid rss_kb args..." for every process on the host (all users: an off-queue JVM need not be ours), or $PSLIST.
ps_list() { if [ -n "$PSLIST" ]; then cat "$PSLIST" 2>/dev/null; else ps -e -ww -o pid= -o ppid= -o rss= -o args= 2>/dev/null; fi; true; }
# offqueue_jvms: one line "pid headroom_kb xmx_kb rss_kb" per java process (argv[0] is java or ends in /java) that is neither a reactor
# nor below one (a reactor is $PAT, a real maven launcher, also under a test's own $PAT, or a live LEDGER launch: no queue launch, maven or
# bb-test's java, and no fork of one is ever off-queue)
# and carries -Xmx<n>[kmgt] among its JVM options, i.e. before the main class, `-jar <jar>` or `-m <module>` (the last one wins, as in the JVM; a bare byte count is accepted too); headroom = max(0, Xmx - RSS).
offqueue_jvms() {
  ps_list | awk -v pat="$PAT" -v mvn='[c]lassworlds[.]launcher[.]Launcher' -v led="$(ledger_live | awk '{ printf "%s ", $2 }')" '
    BEGIN { n = split(led, l, " "); for (i = 1; i <= n; i++) re[l[i]] = 1; n = 0 }
    $1 ~ /^[0-9]+$/ && $2 ~ /^[0-9]+$/ { n++; pid[n] = $1; par[$1] = $2; rss[$1] = $3 + 0; a = $0
      sub(/^[[:space:]]*[0-9]+[[:space:]]+[0-9]+[[:space:]]+[0-9]+[[:space:]]*/, "", a); args[$1] = a; if (a ~ pat || a ~ mvn) re[$1] = 1 }
    END { for (i = 1; i <= n; i++) { p = pid[i]; split(args[p], w, " "); if (w[1] != "java" && w[1] !~ /\/java$/) continue
            for (q = p; q in par && !(q in re) && !(q in seen); q = par[q]) seen[q] = 1
            delete seen; if (q in re) continue
            x = -1; for (j = 2; j in w; j++) { o = w[j]
              if (o !~ /^-/ || o == "-jar" || o == "-m" || o == "--module" || o ~ /^--module=/) break
              if (o ~ /^(-cp|-classpath|-p|--class-path|--module-path|--upgrade-module-path|--add-modules|--limit-modules|--add-opens|--add-exports|--add-reads|--patch-module)$/) { j++; continue }
              if (o ~ /^-Xmx[0-9]+[kKmMgGtT]?$/) { v = substr(o, 5); u = tolower(substr(v, length(v)))
                if (u ~ /[kmgt]/) { v = substr(v, 1, length(v) - 1) + 0; x = (u == "k") ? v : (u == "m") ? v * 1024 : (u == "g") ? v * 1048576 : v * 1073741824 }
                else x = int(v / 1024) } }
            if (x < 0) continue
            h = x - rss[p]; if (h < 0) h = 0; printf "%s %.0f %.0f %.0f\n", p, h, x, rss[p] } }'
}
# offqueue_headroom_kb: the sum of offqueue_jvms headroom, in kB (0 when there is none).
offqueue_headroom_kb() { offqueue_jvms | awk '{ s += $2 } END { printf "%.0f\n", s }'; }
# OFF-QUEUE REACTORS (CTO ruling 2026-11-20; incident cloudbb-5 2026-11-20: a hand-run mvn in ~/v3455d held the host cap for ~45 min).
# offqueue_reactors: one line per maven launcher ($PAT or a real classworlds launcher) the queue did not start, "pid<TAB>startS<TAB>owner<TAB>cwd"
# (startS: epoch seconds; cwd in full, bytes outside 0x20-0x7e shown as ?). A launcher is the queue's own when a `bb-build __run ` process is among
# its ancestors, or when its cgroup holds a running container named temper-* (a temper CI job, as HostReactors.foreign reads it) or bb-*
# (bb-netns-run's isolated build: its tree ends at containerd-shim, not at a waiter). Observation only: it never signals anything, and the cap
# does not read it. A docker that cannot answer leaves a containerised launcher listed (over-reports, never hides). Reads $PROCROOT, the ps list
# (PSLIST seam) and, only when a candidate sits in a container, one `docker ps` (5 s bound, `timeout -s KILL`).
PROCROOT=${BB_TEST_PROC:-/proc}
DOCKERPS=${BB_TEST_DOCKER_PS:-}   # TEST ONLY: a file of "<64-hex id> <name>" lines, read instead of `docker ps`
CO_ROOT=${BB_TEST_CO_ROOT:-$HOME/work/co}
# offq_owner <cwd>: the checkout prefix (~/work/co/v3436i-head -> v3436i), else "unowned".
offq_owner() {
  local r o=unowned
  case "$1" in "$CO_ROOT"/?*) r=${1#"$CO_ROOT"/}; r=${r%%/*}; o=${r%%-*}; [ -n "$o" ] || o=unowned;; esac
  printf '%s\n' "$o"
}
offqueue_reactors() {
  local pid ids="" cg cid hit st t0 clk cwd
  for pid in $(ps_list | awk -v pat="$PAT" -v mvn='[c]lassworlds[.]launcher[.]Launcher' '
      $1 ~ /^[0-9]+$/ && $2 ~ /^[0-9]+$/ { n++; ord[n] = $1; par[$1] = $2; a = $0; sub(/^[[:space:]]*[0-9]+[[:space:]]+[0-9]+[[:space:]]+[0-9]+[[:space:]]*/, "", a); args[$1] = a }
      END { for (i = 1; i <= n; i++) { p = ord[i]; if (args[p] !~ pat && args[p] !~ mvn) continue
              own = 0; delete seen; for (q = par[p]; q in par && !(q in seen); q = par[q]) { seen[q] = 1; if (args[q] ~ /bb-build __run /) { own = 1; break } }
              if (!own) print p } }'); do
    cg=$(cat "$PROCROOT/$pid/cgroup" 2>/dev/null) || continue
    hit=0
    for cid in $(printf '%s\n' "$cg" | grep -Eo '[0-9a-f]{64}' | sort -u); do
      [ -n "$ids" ] || ids=$( { if [ -n "$DOCKERPS" ]; then cat "$DOCKERPS" 2>/dev/null; else timeout -s KILL 5 docker ps --no-trunc --format '{{.ID}} {{.Names}}' 2>/dev/null; fi; } | awk '$1 ~ /^[0-9a-f]{64}$/ && $2 ~ /^(temper|bb)-/ { print $1 }'; echo none)
      case $'\n'"$ids"$'\n' in *$'\n'"$cid"$'\n'*) hit=1;; esac
    done
    [ "$hit" = 0 ] || continue
    cwd=$(readlink "$PROCROOT/$pid/cwd" 2>/dev/null | tr -c '\040-\176\n' '?') && [ -n "$cwd" ] || continue
    st=$(sed 's/^.*) //' "$PROCROOT/$pid/stat" 2>/dev/null | cut -d' ' -f20); t0=$(sed -n 's/^btime //p' "$PROCROOT/stat" 2>/dev/null)
    clk=$(getconf CLK_TCK 2>/dev/null || echo 100)
    case "$st$t0" in ''|*[!0-9]*) continue;; esac
    printf '%s\t%s\t%s\t%s\n' "$pid" $((t0 + st / clk)) "$(offq_owner "$cwd")" "$cwd"
  done
}
# mem_available_gb: "MemAvailable=<x.x>GB" from $MEMINFO, or nothing when it is unreadable or malformed.
mem_available_gb() {
  awk '$1 == "MemAvailable:" { if ($2 ~ /^[0-9]+$/ && $3 == "kB") printf "MemAvailable=%.1fGB\n", $2 / 1048576; exit }' "$MEMINFO" 2>/dev/null || true
}
# mem_held: nothing when MemAvailable minus the off-queue JVM headroom is >= the floor, else the reason ("held: MemAvailable 5.1 GB < floor
# 8 GB", or with headroom "held: MemAvailable 20.0 GB - off-queue JVM headroom 18.0 GB = 2.0 GB < floor 8 GB"). An unreadable or
# malformed meminfo (no MemAvailable line, a non-numeric value, a unit other than kB) never holds the queue. When that test passes and the
# queue has a live claiming launch (QUEUE CLAIMS TO COME), the same minus the launches' claims is tested; its reason names them:
# "held: MemAvailable 20.0 GB - queue claims to come 14.0 GB (t1 6.0 GB, t2 6.0 GB, t3 2.0 GB) = 6.0 GB < floor 8 GB". A config the queue refuses
# (mem_config_refusal) holds everything, first.
mem_held() {
  local fl hr old k cl detail
  old=$(mem_config_refusal); [ -z "$old" ] || { echo "$old"; return 0; }
  fl=$(mem_floor_gb); hr=$(offqueue_headroom_kb)
  old=$(awk -v fl="$fl" -v hr="$hr" '$1 == "MemAvailable:" { if ($2 ~ /^[0-9]+$/ && $3 == "kB" && ($2 - hr) / 1048576 < fl + 0) {
      if (hr > 0) printf "held: MemAvailable %.1f GB - off-queue JVM headroom %.1f GB = %.1f GB < floor %d GB\n", $2 / 1048576, hr / 1048576, ($2 - hr) / 1048576, fl
      else printf "held: MemAvailable %.1f GB < floor %d GB\n", $2 / 1048576, fl }; exit }' "$MEMINFO" 2>/dev/null || true)
  [ -z "$old" ] || { echo "$old"; return 0; }
  read -r k cl detail <<< "$(queue_claims | awk '{ k++; cl += $4; d = d (k > 1 ? ", " : "") $1 " " sprintf("%.1f", $4 / 1048576) " GB" } END { printf "%d %.0f %s\n", k, cl, d }')"
  [ "${k:-0}" -gt 0 ] || return 0
  awk -v fl="$fl" -v hr="$hr" -v cl="$cl" -v d="$detail" '$1 == "MemAvailable:" {
    if ($2 ~ /^[0-9]+$/ && $3 == "kB" && ($2 - hr - cl) / 1048576 < fl + 0) {
      printf "held: MemAvailable %.1f GB", $2 / 1048576
      if (hr > 0) printf " - off-queue JVM headroom %.1f GB", hr / 1048576
      printf " - queue claims to come %.1f GB (%s) = %.1f GB < floor %d GB\n", cl / 1048576, d, ($2 - hr - cl) / 1048576, fl }; exit }' "$MEMINFO" 2>/dev/null || true
}
# mem_config_refusal: nothing, or the reason when the floor is below E (mem_floor_gb < mem_claim_gb, both as resolved): the floor is sized for
# ONE launch's growth, so a floor under E lets a grant through with no room for what the launch will claim (CTO ruling 2026-11-27). a ticket
# submitted under it is queued and held (no submit-time refusal); pick() grants nothing while it holds. Names both values and where each comes from.
mem_config_refusal() {
  local fl e; fl=$(mem_floor_gb); e=$(mem_claim_gb)
  awk -v fl="$fl" -v e="$e" -v ff="$MEMFLOOR" -v ef="$MEMCLAIM" 'BEGIN { if (fl + 0 < e + 0)
    printf "refused: memory floor %s GB (file %s, else BB_MEM_FLOOR_GB, else 8) < queue claim E %s GB (file %s, else 6): raise the floor or lower E\n", fl, ff, e, ef }'
}
# mem_claim_valid: the first line of $MEMCLAIM that is a positive integer of any size (surrounding blanks and leading zeros allowed), as digits.
mem_claim_valid() { sed -n 's/^[[:space:]]*0*\([1-9][0-9]*\)[[:space:]]*$/\1/p' "$MEMCLAIM" 2>/dev/null | head -1; }
# mem_claim_gb: E in GiB: mem_claim_valid, else 6; any other line (0, -3, 1.5, +4, abc, 5x) is skipped, and a missing file or no such line gives 6.
# No environment fallback. Silent by itself (it runs several times per pick); the fallback is made loud once by mem_claim_note.
mem_claim_gb() {
  local n; n=$(mem_claim_valid)
  echo "${n:-6}"
}
# mem_claim_note: when $MEMCLAIM has a non-blank line but none that mem_claim_valid accepts, E silently becoming 6 would hide a typo, so one line goes
# to $Q/mem-claim.log naming the file and the first non-blank line: "<UTC time> mem-claim-gb: file <path>: "<value>" is not a positive integer: E falls
# back to 6 GB". WHERE: that file, because the waiters run with stdout and stderr on /dev/null (bb-build:645), so nothing printed there is ever seen, and
# a held reason would not exist when nothing is held. BOUND: called once per pick, under the queue lock; the stamp $Q/.mem-claim-noted holds the value
# last logged, so the line repeats only when the offending value changes, or after the file was valid or absent in between (the stamp is cleared then).
# A missing, empty or blank-only file is the default, not a typo: no line.
mem_claim_note() {
  local bad stamp=$Q/.mem-claim-noted
  bad=$(sed -n '/[^[:space:]]/{ s/^[[:space:]]*//; s/[[:space:]]*$//; p; q; }' "$MEMCLAIM" 2>/dev/null | tr -c '\040-\176\n' '?' | cut -c1-60)
  if [ -z "$bad" ] || [ -n "$(mem_claim_valid)" ]; then rm -f "$stamp"; return 0; fi
  [ "$(cat "$stamp" 2>/dev/null)" != "$bad" ] || return 0
  printf '%s\n' "$bad" > "$stamp"
  printf '%s mem-claim-gb: file %s: "%s" is not a positive integer: E falls back to 6 GB\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$MEMCLAIM" "$bad" >> "$Q/mem-claim.log"
}
# queue_container_pids <ticket id>...: "bb-<id>:<pid>" per isolated launch whose container bb-<id> is running (pid = the container's init
# as the host sees it); one `docker inspect` for all of them, 5 s bound (`timeout -s KILL`: a docker that ignores TERM still ends at 5 s). Gone, not running (pid 0), no docker, no answer in time: no line.
queue_container_pids() {
  [ $# -gt 0 ] || return 0
  timeout -s KILL 5 docker inspect -f '{{.Name}} {{.State.Pid}}' "$@" 2>/dev/null | awk '$1 ~ /^\/bb-/ && $2 ~ /^[1-9][0-9]*$/ { sub(/^\//, "", $1); printf "%s:%s ", $1, $2 }' || true
}
# queue_claims: one line "ticket pid tree_rss_kb claim_kb" per live ledger launch that claims (a bb-hold ticket, kind=bb-hold in running/<id>, claims
# nothing). tree_rss_kb = RSS of the launch pid and all its descendants in the ps list, plus for an isolated ticket (iso=1) the descendants of its
# container's init pid (queue_container_pids); claim_kb = max(0, E - tree_rss_kb).
queue_claims() {
  local id p s w led="" names="" cps=""
  while read -r id p s w; do
    [ -n "$id" ] || continue
    [ "$(field "$Q/running/$id" kind)" = bb-hold ] && continue
    led="$led$id:$p "
    [ "$(field "$Q/running/$id" iso)" != 1 ] || names="$names bb-$id"
  done <<< "$(ledger_live)"
  [ -n "$led" ] || return 0
  cps=$(queue_container_pids $names)
  ps_list | awk -v eg="$(mem_claim_gb)" -v led="$led" -v cps="$cps" '
    $1 ~ /^[0-9]+$/ && $2 ~ /^[0-9]+$/ { par[$1] = $2; rss[$1] = $3 + 0 }
    function tree(root,   p, q, g, s) { s = 0
      for (p in par) { q = p; g = 0; while (q != root && (q in par) && g < 64) { q = par[q]; g++ }
        if (q == root) s += rss[p] }
      return s }
    END { e = eg * 1048576; n = split(led, l, " "); m = split(cps, k, " "); for (j = 1; j <= m; j++) { split(k[j], u, ":"); cpid[u[1]] = u[2] }
          for (i = 1; i <= n; i++) { split(l[i], t, ":"); root = t[2]; sum = tree(root)
            if (("bb-" t[1]) in cpid) sum += tree(cpid[("bb-" t[1])])
            c = e - sum; if (c < 0) c = 0; printf "%s %s %.0f %.0f\n", t[1], root, sum, c } }'
}
# grant_record <ticket file>: record what the host looked like at the grant, for #131's OOM verdict: mem_avail_kb_grant=<MemAvailable kB>
# and oom_kill_grant=<oom_kill from $VMSTAT>; a source that cannot be read writes no line. Called by pick, for the ticket it grants to its own caller.
grant_record() {
  local a o
  a=$(awk '$1 == "MemAvailable:" && $2 ~ /^[0-9]+$/ { print $2; exit }' "$MEMINFO" 2>/dev/null || true)
  o=$(awk '$1 == "oom_kill" && $2 ~ /^[0-9]+$/ { print $2; exit }' "$VMSTAT" 2>/dev/null || true)
  [ -z "$a" ] || echo "mem_avail_kb_grant=$a" >> "$1"
  [ -z "$o" ] || echo "oom_kill_grant=$o" >> "$1"
}

# to_done <ticket file>: log a ticket that has just got its terminal state lines, then move it to done/. Caller holds the queue lock.
# Log BEFORE the move (vbt5 M2): done/<id> is what every poller waits for, so nothing of the ticket's may be written after it appears.
# With the log after the move, a test that returned on done/<id> had its TempDir deleted while the waiter's `>> $TLOG` re-created
# log.tsv at the root: JUnit "Failed to close extension context", DirectoryNotEmpty on <root> (CI run 44763520377).
to_done() { local id=${1##*/}; ticket_log "$1"; mv "$1" "$Q/done/$id"; return 0; }
# utc <epoch>: ISO-8601 UTC, or '-' for an empty/zero value.
utc() { case "$1" in ''|0|*[!0-9]*) echo -;; *) date -u -d "@$1" +%Y-%m-%dT%H:%M:%SZ;; esac; }
# ticket_log <ticket file>: append ONE line to $TLOG (append-only, never rewritten): a single printf of < 4000 bytes (below PIPE_BUF) to
# an O_APPEND fd, issued under the queue lock. A header line is written first if the file is empty. Columns, tab separated:
#   host ticket owner checkout port_group group_id enqueued granted ended wait_s run_s rc state args
# times ISO-8601 UTC; group_id = isolated slot number, "host" (host-exclusive group ticket) or '-'; wait_s = granted-enqueued (never
# granted: ended-enqueued); run_s = ended-granted; rc '-' when the ticket has none (abandoned, expired, orphaned); state = the
# ticket's last state=, or refused when the ticket has a refused= field (a bb-test resolved-junit refusal); args with tabs/newlines
# folded to spaces and cut so the line fits.
ticket_log() {
  local f=$1 cr st en g gid rc ws=- rs=- line a
  cr=$(created_s "$f"); st=$(field "$f" started); en=$(field "$f" ended); g=$(field "$f" group); rc=$(field "$f" rc)
  case "$st" in *[!0-9]*) st="";; esac; case "$en" in *[!0-9]*) en="";; esac
  gid=-; if [ "$g" = 1 ]; then if [ "$(field "$f" iso)" = 1 ]; then gid=$(field "$f" group_slot); gid=${gid:--}; else gid=host; fi; fi
  if [ "$cr" != 0 ]; then if [ -n "$st" ]; then ws=$((st - cr)); elif [ -n "$en" ]; then ws=$((en - cr)); fi; fi
  if [ -n "$st" ] && [ -n "$en" ]; then rs=$((en - st)); fi
  a=$(field "$f" args | tr '\t\n\r' '   ')
  line=$(printf '%s\t' "$(hostname -s 2>/dev/null || hostname)" "${f##*/}" "$(field "$f" owner)" "$(field "$f" co)" "${g:-0}" "$gid" \
    "$(utc "$cr")" "$(utc "$st")" "$(utc "$en")" "$ws" "$rs" "${rc:--}" "$( [ -z "$(field "$f" refused)" ] && field "$f" state || echo refused)")
  a=${a:0:$((3990 - ${#line}))}
  [ -s "$TLOG" ] || printf 'host\tticket\towner\tcheckout\tport_group\tgroup_id\tenqueued\tgranted\tended\twait_s\trun_s\trc\tstate\targs\n' >> "$TLOG"
  printf '%s%s\n' "$line" "$a" >> "$TLOG"
}
