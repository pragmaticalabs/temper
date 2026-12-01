#!/usr/bin/env bash
# v1-quiet.sh -- the shell evaluator of the h-local rows of temper v2 design 13.2: is this host quiet of v1?
#
#   ssh <h> bash -s < ops/bb/v1-quiet.sh        (as `aether`; no arguments, no --gate mode, reads only, writes nothing)
#
# v1_quiet(h) <=> for every row: the fence reads `closed` AND the confirmation reads `empty`. One output line per row:
#     <row> fence=<closed|open|half|offhost> confirm=<empty|NOT-EMPTY|UNREADABLE>
# then, for each row that is not closed/empty, indented `<row>: <reason>` lines naming the input that made it so, then
#     v1_quiet=<true|false> [rows: <the rows that made it false>]
# exit status: 0 true, 1 false. A read that cannot be made is UNREADABLE, never `empty`; a fence that cannot be read is `half`.
#
# Scope: the rows read here are the ones whose evidence lives on h: queue, offq, accept (shell form), sched, resident, and
# the process/container confirmations of units and routed. The two fences that live off h (units: the controller's
# [[hosts]] retireAt block on bigboy; routed: the Mac's registry) print `offhost`; the move script reads them and ANDs them in.
#
# One attribution, by construction (design 13.3.3): a confirmation reads only a mark the row's creator writes at creation: a
# ticket file (queue), a launcher argv read by offqueue_reactors or a snapshot-listed file's exec identity (offq), a temper.job
# label or its job id on the SYSTEM daemon (units, accept), a listed program by exec identity (resident, routed, sched), a
# worker run copy by place (resident inside ~/.temper, accept outside). Every process read starts by excluding temper.slice and
# every container scope of temper-docker (v2's party). Nothing inherits a mark from an ancestor; a process with no mark of its own
# is in no row. No read lists "any process" and none carries a per-host allow list: the lists below are the host's v1_entrances
# and v1_processes (design 13.2), the recorded command= set is the host's pre-state; each can be set by a V1Q_* variable.
#
# Inputs (defaults are cloudbb-9/cloudbb-10's; V1Q_* variables override them, and the tests use V1Q_PROC / PATH shims):
#   V1Q_PROC            proc root (default /proc)
#   V1Q_DOCKER_HOST     the system daemon (default unix:///var/run/docker.sock; always passed with -H, never the caller's DOCKER_HOST)
#   V1Q_V2_DOCKER_SOCK  temper-docker's socket (default /run/temper-docker.sock); its containers' scopes are v2's, not v1's
#   V1Q_USER_UNITS      the host's listed user timers          (default bb-co-gc.timer bb-co-gc-pressure.timer bb-probe-reap.timer)
#   V1Q_SYSTEM_UNITS    the host's listed system units         (default none; bigboy: bb-jdk-update.timer kiln.service)
#   V1Q_CRON_TOOLS      tools whose crontab lines are listed   (default bb-sockwatch)
#   V1Q_SCHED_PROGRAMS  programs the listed units run          (default bb-co-gc bb-probe-reap)
#   V1Q_RESIDENT_PROGRAMS programs v1 keeps running            (default bb-sockwatch)
#   V1Q_ROUTED_PROGRAMS programs the lane tools run            (default bb-checkout)
#   V1Q_COMMANDS        the recorded pre-state set of command= values in ~/.ssh/authorized_keys, one per line
#                       (default `exec ~/.temper/bin/worker-launch`)
#   V1Q_CRONTAB_SAVED   the crontab saved at close, for sched's `open` read (default ~/work/crontab.pre-s0a)
# bash >= 4.4 (mapfile -d), GNU find/stat/md5sum/timeout.

Q=$HOME/work/queue
TOOLS=$HOME/tools
PROC=${V1Q_PROC:-/proc}
SYSDOCKER=${V1Q_DOCKER_HOST:-unix:///var/run/docker.sock}
V2SOCK=${V1Q_V2_DOCKER_SOCK:-/run/temper-docker.sock}
USER_UNITS=${V1Q_USER_UNITS-bb-co-gc.timer bb-co-gc-pressure.timer bb-probe-reap.timer}
SYSTEM_UNITS=${V1Q_SYSTEM_UNITS-}
CRON_TOOLS=${V1Q_CRON_TOOLS-bb-sockwatch}
SCHED_PROGRAMS=${V1Q_SCHED_PROGRAMS-bb-co-gc bb-probe-reap}
RESIDENT_PROGRAMS=${V1Q_RESIDENT_PROGRAMS-bb-sockwatch}
ROUTED_PROGRAMS=${V1Q_ROUTED_PROGRAMS-bb-checkout}
RECORDED_COMMANDS=${V1Q_COMMANDS-exec ~/.temper/bin/worker-launch}
CRONTAB_SAVED=${V1Q_CRONTAB_SAVED:-$HOME/work/crontab.pre-s0a}
ACC_JOB_MIN=700000000000   # the acceptance store's job-id offset (AcceptanceStack.java:70)

ROWS=(queue offq units accept sched resident routed)
declare -A FENCE CONF WHY HIT

why() { WHY[$1]+="  $1: $2"$'\n'; }
hit() { HIT[$1]+="$2"$'\n'; }
has_x() { local m=${1: -3}; [[ $m == *[1357]* ]]; }

# ---- v2's party and the process table ------------------------------------------------------------------------------------
declare -A V2ID          # container ids of temper-docker's store
load_v2_ids() {
  [ -e "$V2SOCK" ] || return 0
  local id
  while read -r id; do [[ $id =~ ^[0-9a-f]{64}$ ]] && V2ID[$id]=1; done < <(timeout -s KILL 20 docker -H "unix://$V2SOCK" ps -aq --no-trunc 2>/dev/null </dev/null)
}
# is_v2 <pid>: in the top-level temper.slice (a cgroup path that BEGINS with it: a user manager's own slice named temper, or any
# path that only contains the name, is the login partition's), or in a docker-<id>.scope of temper-docker. Place, never a name.
is_v2() {
  local cg id l p
  { cg=$(<"$PROC/$1/cgroup"); } 2>/dev/null || return 1
  while IFS= read -r l; do
    p=${l#*:*:}
    [[ $p == /temper.slice || $p == /temper.slice/* ]] && return 0
    for id in "${!V2ID[@]}"; do [[ $p == *"/docker-$id.scope"* ]] && return 0; done
  done <<< "$cg"
  return 1
}

# exec identity (design 13.3.3 e1): the path the process was started with: argv[0], or the script argument under an interpreter.
# The script is the first argument that is neither an option nor the argument an option takes: `bash -o pipefail copy`, `bash +x copy`,
# `bash -O extglob copy`, `bash --rcfile f copy`, `env -u X bash copy`. `--` ends the options. A command string (-c, -e, -m) is no file.
exec_arg() {
  local s=0 n=${#argv[@]} a0 b i x interp
  while ((s < n)); do
    a0=${argv[s]}; b=${a0##*/}
    case $b in
      bash|sh|dash|zsh|ksh) interp=shell ;;
      python|python[0-9]*) interp=python ;;
      perl|ruby) interp=$b ;;
      env) interp=env ;;
      *) printf '%s' "$a0"; return ;;
    esac
    for ((i = s + 1; i < n; i++)); do
      x=${argv[i]}
      if [ "$x" = -- ]; then
        if [ "$interp" = env ]; then s=$((i + 1)); continue 2; fi
        ((i + 1 < n)) && printf '%s' "${argv[i+1]}"; return
      fi
      case $interp in
        shell)
          case $x in
            --rcfile|--init-file) i=$((i + 1)); continue ;;
            -[!-]*[oO]|+[!-]*[oO]) i=$((i + 1)); continue ;;   # -o NAME, -O NAME, and a cluster ending in one (-eo NAME)
            -[!-]*c*) return ;;
            -*|+*) continue ;;
          esac ;;
        python)
          case $x in
            -W|-X|-Q) i=$((i + 1)); continue ;;
            -[!-]*[cm]) return ;;
            -*) continue ;;
          esac ;;
        perl)
          case $x in
            -I) i=$((i + 1)); continue ;;
            -[IMm]*) continue ;;
            -[!-]*[eE]) return ;;
            -*) continue ;;
          esac ;;
        ruby)
          case $x in
            -I|-r|-C|-E|-F) i=$((i + 1)); continue ;;
            -[!-]*e) return ;;
            -*) continue ;;
          esac ;;
        env)
          case $x in
            -u|-C|--unset|--chdir) i=$((i + 1)); continue ;;
            -*|*=*) continue ;;
            *) s=$i; continue 2 ;;
          esac ;;
      esac
      printf '%s' "$x"; return
    done
    return
  done
}

declare -A PROG_ID PROG_NAME PROG_ROW
overlap=""
# register_programs <row> <names...>: the listed files of ~/tools of one row, by (st_dev, st_ino) and by name
register_programs() {
  local row=$1 n line id nm; shift
  local -a names=()
  for n in "$@"; do
    if [ -n "${PROG_ROW[$n]:-}" ] && [ "${PROG_ROW[$n]}" != "$row" ]; then overlap+="$n (${PROG_ROW[$n]}, $row) "; continue; fi
    PROG_ROW[$n]=$row; PROG_NAME[$n]=$row; names+=("$n")
  done
  [ "${#names[@]}" -gt 0 ] || return 0
  while read -r line; do
    id=${line%% *}; nm=${line#* }
    PROG_ID[$id]=$row:${nm##*/}
  done < <(cd "$TOOLS" 2>/dev/null && stat -L -c '%d:%i %n' -- "${names[@]}" 2>/dev/null </dev/null)
}

# scan_procs: one pass over the process table; each process is tested against every row's own marks
declare -A PEXE
scan_procs() {
  local d pid cg a i row name path line id
  local -a argv
  declare -A candidate pathid
  local pids=()
  for d in "$PROC"/[0-9]*; do
    pid=${d##*/}; [[ $pid =~ ^[0-9]+$ ]] || continue
    [ "$pid" != "$$" ] || continue
    { mapfile -d '' -t argv < "$d/cmdline"; } 2>/dev/null || continue
    [ "${#argv[@]}" -gt 0 ] || continue
    is_v2 "$pid" && continue
    a=$(exec_arg)
    [ -z "$a" ] || PEXE[$pid]=$a
    [[ $a == /* ]] && candidate[$a]=1
    ARGV_OF[$pid]=$(printf '%s\x1f' "${argv[@]}")
    pids+=("$pid")
  done
  if [ "${#candidate[@]}" -gt 0 ]; then
    while read -r line; do pathid[${line#* }]=${line%% *}; done < <(stat -L -c '%d:%i %n' -- "${!candidate[@]}" 2>/dev/null </dev/null)
  fi
  for pid in "${pids[@]}"; do
    a=${PEXE[$pid]:-}
    if [ -n "$a" ]; then
      row=""
      if [[ $a == /* ]]; then id=${pathid[$a]:-}; [ -z "$id" ] || row=${PROG_ID[$id]:-}
      else name=${a##*/}; [ -z "${PROG_NAME[$name]:-}" ] || row=${PROG_NAME[$name]}:$name; fi
      [ -z "$row" ] || hit "${row%%:*}" "pid $pid runs ${row#*:} (exec identity of ${a})"
    fi
    mapfile -d $'\x1f' -t argv < <(printf '%s' "${ARGV_OF[$pid]}")   # not `read`: an element may hold a newline
    for ((i = 0; i < ${#argv[@]} - 1; i++)); do
      [ "${argv[i]}" = -jar ] || continue
      path=${argv[i+1]}
      case $path in
        "$HOME"/.temper/run/worker-*.jar) hit resident "pid $pid is v1's worker $path" ;;
        */.temper/run/worker-*.jar) hit accept "pid $pid is a worker run copy outside $HOME/.temper: $path" ;;
      esac
    done
    # routed: a git-receive-pack of the probes repository (a listed program and its subject). git takes the path as the pusher spelled it:
    # `work/probes.git`, `work/probes` (git appends .git), `~/work/probes`, an absolute path, a trailing slash, quotes, or a symlink to it.
    case ${argv[0]##*/} in
      git-receive-pack|git)
        if [ "${argv[0]##*/}" = git-receive-pack ] || [[ " ${argv[*]:1} " == *" receive-pack "* ]]; then
          for a in "${argv[@]:1}"; do
            is_probes_repo "$a" && hit routed "pid $pid is a git-receive-pack of $a"
          done
        fi ;;
    esac
  done
}
# is_probes_repo <argv element>: does it name ~/work/probes.git: by suffix (D names `work/probes.git`, any prefix), or by identity
# (st_dev, st_ino) when the pusher spelled a symlink to it? git appends .git to a path that has none.
is_probes_repo() {
  local a=$1 real=$HOME/work/probes.git
  a=${a#\'}; a=${a%\'}; a=${a%/}; a=${a%.git}
  [[ $a == */work/probes || $a == work/probes ]] && return 0
  case $a in "~/"*) a=$HOME/${a#"~/"} ;; /*) ;; *) a=$HOME/$a ;; esac   # a relative path is relative to the home sshd starts git in
  [ -d "$real" ] || return 1
  { [ -d "$a.git" ] && [ "$a.git" -ef "$real" ]; } || { [ -d "$a" ] && [ "$a" -ef "$real" ]; }
}
declare -A ARGV_OF

# ---- row queue ------------------------------------------------------------------------------------------------------------
row_queue() {
  local d both=1
  for d in waiting running; do [ -d "$Q/$d" ] || { both=0; why queue "$Q/$d does not exist"; }; done
  if [ -e "$Q/CLOSED-V2" ] && [ -e "$Q/CLOSED-V2.modes" ] && [ "$both" = 1 ] \
     && [ -z "$(find "$Q/waiting" "$Q/running" -maxdepth 0 -perm /222 2>/dev/null)" ]; then
    FENCE[queue]=closed
  elif [ ! -e "$Q/CLOSED-V2" ] && [ ! -e "$Q/CLOSED-V2.modes" ] && [ "$both" = 1 ] \
       && [ -z "$(find "$Q/waiting" "$Q/running" -maxdepth 0 ! -perm -u+w 2>/dev/null)" ]; then
    FENCE[queue]=open
  else
    FENCE[queue]=half
    [ -e "$Q/CLOSED-V2" ] || why queue "no CLOSED-V2 marker"
    [ -e "$Q/CLOSED-V2.modes" ] || why queue "no CLOSED-V2.modes record"
    for d in waiting running; do [ -z "$(find "$Q/$d" -maxdepth 0 -perm /222 2>/dev/null)" ] || why queue "$d/ has a write bit"; done
  fi
  local e rc
  e=$(find -H "$Q/waiting" "$Q/running" -mindepth 1 -print 2>/dev/null </dev/null; echo "rc=$?")
  rc=${e##*rc=}; e=${e%rc=*}
  if [ "$rc" != 0 ]; then CONF[queue]=UNREADABLE; why queue "waiting/ or running/ could not be listed (find rc $rc)"
  elif [ -z "$e" ]; then CONF[queue]=empty
  else CONF[queue]=NOT-EMPTY; why queue "tickets in flight: $(printf '%s' "$e" | head -3 | tr '\n' ' ')"; fi
}

# ---- row offq -------------------------------------------------------------------------------------------------------------
SNAP=$Q/CLOSED-V2.noexec
declare -a SN_NAME SN_MD5 SN_MODE
# snapshot_load <file>: `<mode-before> <md5> <name>` lines (the file as it exists on cloudbb-10: the non-installed files only)
snapshot_load() {
  SN_NAME=(); SN_MD5=(); SN_MODE=()
  local m h n bad=0
  [ -r "$1" ] || return 1
  while read -r m h n; do
    [ -n "$m$h$n" ] || continue
    if [[ $m =~ ^[0-7]{3,4}$ && $h =~ ^[0-9a-f]{32}$ && -n $n && $n != */* && $n != . && $n != .. ]]; then
      SN_MODE+=("$m"); SN_MD5+=("$h"); SN_NAME+=("$n")
    else bad=1; fi
  done < "$1"
  [ "$bad" = 0 ] && [ "${#SN_NAME[@]}" -gt 0 ]
}
copy_suffix='(\.(bak|pre|prev|closed-v2|orig|old|save|new|tmp|swp)([.-]|$)|~$)'
# tools_state <names...>: md5 and mode of those files under ~/tools into NOW_MD5 / NOW_MODE
declare -A NOW_MD5 NOW_MODE
tools_state() {
  NOW_MD5=(); NOW_MODE=()
  [ "$#" -gt 0 ] || return 0
  local s n
  while read -r s n; do NOW_MD5[$n]=$s; done < <(cd "$TOOLS" 2>/dev/null && md5sum -- "$@" 2>/dev/null </dev/null | sed 's/^\([0-9a-f]*\)  /\1 /')
  while read -r s n; do NOW_MODE[$n]=$s; done < <(cd "$TOOLS" 2>/dev/null && stat -L -c '%a %n' -- "$@" 2>/dev/null </dev/null)
}
# offq_listing_equals_snapshot: the fence read, as the file that exists records it
offq_listing_equals_snapshot() {
  local i n want bad=0 e t m
  snapshot_load "$SNAP" || { why offq "snapshot $SNAP is absent, unreadable, empty or malformed"; return 1; }
  tools_state "${SN_NAME[@]}"
  declare -A listed
  for i in "${!SN_NAME[@]}"; do
    n=${SN_NAME[i]}; listed[$n]=1
    if [ -z "${NOW_MD5[$n]:-}" ]; then why offq "listed file missing: $n"; bad=1; continue; fi
    [ "${NOW_MD5[$n]}" = "${SN_MD5[i]}" ] || { why offq "md5 differs from the snapshot: $n"; bad=1; }
    printf -v want '%o' $(( 8#${SN_MODE[i]} & ~8#111 ))
    [ "${NOW_MODE[$n]}" = "$want" ] || { why offq "mode of $n is ${NOW_MODE[$n]}, the snapshot's after-mode is $want"; bad=1; }
  done
  # no other file: an unlisted entry is an installed tool (executable, no old-copy suffix) or the listing no longer equals the snapshot
  while read -r t m e; do
    [ "$t" != d ] || continue
    [ -z "${listed[$e]:-}" ] || continue
    if [[ $e =~ $copy_suffix ]]; then why offq "file not in the snapshot, an old copy: $e"; bad=1
    elif ! has_x "$m"; then why offq "file not in the snapshot and not an installed tool (not executable): $e"; bad=1; fi
  done < <(find -H "$TOOLS" -mindepth 1 -maxdepth 1 -printf '%y %m %f\n' 2>/dev/null </dev/null)
  # R5-4: an install after the snapshot. An unlisted file whose ctime is newer than the snapshot's mtime was put there after the snapshot
  # (an executable under an installed tool's name cannot be told apart by name; its change time can).
  while read -r e; do why offq "file not in the snapshot, changed after it: $e"; bad=1
  done < <(find -H "$TOOLS" -mindepth 1 -maxdepth 1 ! -type d -newercm "$SNAP" -printf '%f\n' 2>/dev/null </dev/null | while read -r e; do [ -n "${listed[$e]:-}" ] || echo "$e"; done)
  [ ! -e "$TOOLS/bb-build-direct" ] || { why offq "bb-build-direct is present (it is renamed to .closed-v2 on a closed host)"; bad=1; }
  grep -q 'closed_v2' "$TOOLS/bb-build" 2>/dev/null || { why offq "the installed bb-build carries no closed_v2 refusal"; bad=1; }
  [ "$bad" = 0 ]
}
# offq_open: the inverse's read: no snapshot, its .reopened twin lists every file back at its md5 and before-mode
offq_open() {
  local i n b want
  [ ! -e "$SNAP" ] && [ -e "$SNAP.reopened" ] || return 1
  snapshot_load "$SNAP.reopened" || return 1
  [ -z "$(find -H "$TOOLS" -maxdepth 1 -name '*.closed-v2' -print -quit 2>/dev/null)" ] || return 1
  local -a probe=()
  for i in "${!SN_NAME[@]}"; do n=${SN_NAME[i]}; probe+=("${n%.closed-v2}"); done
  tools_state "${probe[@]}"
  for i in "${!SN_NAME[@]}"; do
    n=${SN_NAME[i]}; b=${n%.closed-v2}
    [ "${NOW_MD5[$b]:-}" = "${SN_MD5[i]}" ] || return 1
    [ "$b" != "$n" ] && continue                      # the renamed-back bb-build-direct: present at its md5 is the read
    [ "${NOW_MODE[$b]:-}" = "$(printf '%o' $((8#${SN_MODE[i]})))" ] || return 1
  done
}
row_offq() {
  if offq_listing_equals_snapshot; then FENCE[offq]=closed
  elif offq_open; then FENCE[offq]=open
  else FENCE[offq]=half; fi
  # confirmation: no off-queue reactor (offqueue_reactors, LIB_READONLY=1, as `bb-queue offq` reads it); no process whose exec
  # identity is a file the snapshot lists as made non-executable (hits from scan_procs)
  local lib=$TOOLS/bb-queue-lib.sh out pid unreadable=0 line
  if [ ! -r "$lib" ]; then unreadable=1; why offq "$lib is unreadable: the reactor read cannot run"
  else
    out=$( ( LIB_READONLY=1; [ -z "${V1Q_PROC:-}" ] || export BB_TEST_PROC=$V1Q_PROC; . "$lib" >/dev/null 2>&1 </dev/null
             type offqueue_reactors >/dev/null 2>&1 || exit 98; offqueue_reactors; exit 0 ) 2>/dev/null </dev/null; echo "rc=$?")
    case ${out##*rc=} in
      0) while IFS=$'\t' read -r pid line; do
           [[ $pid =~ ^[0-9]+$ ]] || continue
           is_v2 "$pid" && continue
           hit offq "pid $pid is an off-queue reactor (${line#*$'\t'})"
         done <<< "${out%rc=*}" ;;
      *) unreadable=1; why offq "offqueue_reactors could not be read (rc ${out##*rc=})" ;;
    esac
  fi
  if [ -n "${HIT[offq]:-}" ]; then CONF[offq]=NOT-EMPTY; why offq "$(printf '%s' "${HIT[offq]}" | head -3 | tr '\n' ';')"
  elif [ "$unreadable" = 1 ]; then CONF[offq]=UNREADABLE
  else CONF[offq]=empty; fi
}

# ---- docker: the system daemon, through the root reader's own argv ----------------------------------------------------------
DOCK_OK=0; DOCK=""
read_docker() {
  local out
  out=$(timeout -s KILL 30 docker -H "$SYSDOCKER" ps -a --no-trunc --filter label=temper.job --format '{{json .}}' 2>/dev/null </dev/null; echo "rc=$?")
  if [ "${out##*rc=}" = 0 ]; then DOCK_OK=1; DOCK=${out%rc=*}; fi
}
# label <labels-string> <key>
label() { local l=",$1,"; l=${l#*,$2=}; [ "$l" != ",$1," ] || return 0; printf '%s' "${l%%,*}"; }
# classify_containers: units' = a temper.job container (any state) that is not accept's; accept's = temper.instance=acceptance OR temper.job >= 7e11
classify_containers() {
  local line id state names labels job inst acc
  while IFS= read -r line; do
    [ -n "$line" ] || continue
    id=$(sed -n 's/.*"ID":"\([^"]*\)".*/\1/p' <<< "$line"); state=$(sed -n 's/.*"State":"\([^"]*\)".*/\1/p' <<< "$line")
    names=$(sed -n 's/.*"Names":"\([^"]*\)".*/\1/p' <<< "$line"); labels=$(sed -n 's/.*"Labels":"\([^"]*\)".*/\1/p' <<< "$line")
    job=$(label "$labels" temper.job); inst=$(label "$labels" temper.instance)
    acc=0
    [ "$inst" = acceptance ] && acc=1
    if [[ $job =~ ^[0-9]{1,15}$ ]] && (( 10#$job >= ACC_JOB_MIN )); then acc=1; fi
    if [ "$acc" = 1 ]; then
      case $state in running|restarting|paused) hit accept "container ${id:0:12} $names ($state) is the acceptance stack's: job=$job instance=$inst" ;; esac
    else
      hit units "container ${id:0:12} $names ($state) is the live instance's: job=$job instance=${inst:-<none>}"
    fi
  done <<< "$DOCK"
}

# ---- row units ------------------------------------------------------------------------------------------------------------
row_units() {
  FENCE[units]=offhost
  local m bad="" d
  if [ "$DOCK_OK" != 1 ]; then CONF[units]=UNREADABLE; why units "docker on $SYSDOCKER could not be read"; return; fi
  while IFS= read -r m; do
    [ -n "$m" ] || continue
    d=${m%/*}
    [ -e "$d/rc" ] || bad+="$d "
  done < <(find -H "$HOME/.temper/jobs" -type f -name marker -path '*/.temper/marker' 2>/dev/null </dev/null)
  [ -z "$bad" ] || hit units "unit directory with a marker and no rc: $bad"
  if [ -n "${HIT[units]:-}" ]; then CONF[units]=NOT-EMPTY; why units "$(printf '%s' "${HIT[units]}" | head -3 | tr '\n' ';')"; else CONF[units]=empty; fi
}

# ---- row accept -----------------------------------------------------------------------------------------------------------
row_accept() {
  local got want
  # sshd matches option names case-insensitively (COMMAND=, Command=) and reads authorized_keys2 as well (AuthorizedKeysFile's default)
  got=$(sed -n -E 's/^(.*[, ])?command="(([^"\\]|\\.)*)".*$/\2/Ip' "$HOME/.ssh/authorized_keys" "$HOME/.ssh/authorized_keys2" 2>/dev/null </dev/null | sed 's/\\"/"/g' | sort -u)
  want=$(printf '%s\n' "$RECORDED_COMMANDS" | sort -u)
  if [ -e "$HOME/temper-acceptance" ]; then FENCE[accept]=half; why accept "$HOME/temper-acceptance exists (the fast path: the host tier may be installed)"
  elif [ "$got" = "$want" ]; then FENCE[accept]=closed
  else FENCE[accept]=half; why accept "the command= set of authorized_keys differs from the recorded set: [$(printf '%s' "$got" | tr '\n' '|')] vs [$(printf '%s' "$want" | tr '\n' '|')]"; fi
  if [ "$DOCK_OK" != 1 ]; then CONF[accept]=UNREADABLE; why accept "docker on $SYSDOCKER could not be read"; return; fi
  if [ -n "${HIT[accept]:-}" ]; then CONF[accept]=NOT-EMPTY; why accept "$(printf '%s' "${HIT[accept]}" | head -3 | tr '\n' ';')"; else CONF[accept]=empty; fi
}

# ---- row sched ------------------------------------------------------------------------------------------------------------
TC=""; JBLIND=0
unit_state() {   # unit_state <system|user> <unit>: enabled | disabled | not-found | unreadable | <other state>
  local scope=$1 u=$2 out rc
  if [ "$scope" = user ]; then
    [ -n "${XDG_RUNTIME_DIR:-}" ] || export XDG_RUNTIME_DIR=/run/user/$(id -u)
    out=$(systemctl --user is-enabled "$u" 2>&1 </dev/null); rc=$?
  else out=$(systemctl is-enabled "$u" 2>&1 </dev/null); rc=$?; fi
  case $out in
    enabled|enabled-runtime) echo enabled ;;
    disabled|masked|masked-runtime|not-found) echo "$out" ;;
    *"No such file"*|*"not found"*|*"does not exist"*|*"Failed to get unit file state"*) echo not-found ;;
    "") echo unreadable ;;
    *"Failed to connect"*|*"bus"*) echo unreadable ;;
    *) echo "$out" | head -1 ;;
  esac
}
# C-J1 (CTO): the sched fence is static. It reads closed only if, for each of five world-readable sources, the md5 of the source's
# exact form equals its line in CLOSED-V2.sched (written at T_c: `<md5> <name>`), and none of them starts a listed v1 tool. The forms
# are the baseline generator's, byte for byte. A missing or unreadable baseline is not closed. Residual (printed): a start by hand as
# root, or by a path none of the five lists, is not seen by this fence.
SCHED_BASE=${V1Q_SCHED_BASELINE:-$Q/CLOSED-V2.sched}
ETC_CRONTAB=${V1Q_ETC_CRONTAB:-/etc/crontab}
ETC_CROND=${V1Q_ETC_CROND:-/etc/cron.d}
SCHED_SOURCES="crontab-l etc-crontab etc-cron.d list-timers atq"
SCHED_OK=1; SRC_CRONTAB_L=""
src_form() {   # (the forms are ~/IdeaProjects/oss/internal/temper-v2/s0a/V5-sched-src.sh's src()) src_form <name>: the source's exact form on stdout; rc != 0 when it cannot be read
  local o rc f
  case $1 in
    crontab-l)    # stdout only, as the generator's `crontab -l 2>/dev/null`; a failure other than "no crontab for" is unreadable
      o=$(crontab -l 2>/dev/null </dev/null; echo "rc=$?"); rc=${o##*rc=}; o=${o%rc=*}
      if [ "$rc" != 0 ]; then [[ $(crontab -l 2>&1 >/dev/null </dev/null) == *"no crontab for"* ]] || return 1; o=""; fi
      printf '%s' "$o" ;;
    etc-crontab) [ -r "$ETC_CRONTAB" ] || return 1; cat "$ETC_CRONTAB" ;;
    etc-cron.d)  [ -d "$ETC_CROND" ] || return 1; for f in "$ETC_CROND"/*; do echo "== $f"; cat "$f"; done </dev/null ;;
    list-timers)  # systemctl list-timers --all -o json, as sorted `unit activates` lines (python3 sorts by unit)
      o=$(timeout -s KILL 30 systemctl list-timers --all -o json 2>/dev/null </dev/null; echo "rc=$?"); rc=${o##*rc=}; o=${o%rc=*}
      [ "$rc" = 0 ] || return 1
      printf '%s' "$o" | python3 -c 'import json,sys; [print(t["unit"], t["activates"]) for t in sorted(json.load(sys.stdin), key=lambda t: t["unit"])]' ;;
    atq) o=$(atq 2>/dev/null </dev/null; echo "rc=$?"); rc=${o##*rc=}; o=${o%rc=*}; [ "$rc" = 0 ] || return 1; printf '%s' "$o" ;;
  esac
}
sched_sources() {
  local n form frc md5 want tool u line have_base=1
  SCHED_OK=1
  if [ ! -r "$SCHED_BASE" ]; then have_base=0; SCHED_OK=0; why sched "no readable baseline $SCHED_BASE: the sched fence cannot be closed"; fi
  for n in $SCHED_SOURCES; do
    form=$(src_form $n; echo "rc=$?"); frc=${form##*rc=}; form=${form%rc=*}
    if [ "$frc" != 0 ]; then SCHED_OK=0; why sched "source $n could not be read"; continue; fi
    [ "$n" != crontab-l ] || SRC_CRONTAB_L=$form
    if [ "$have_base" = 1 ]; then
      md5=$(printf '%s' "$form" | md5sum | cut -d' ' -f1)
      want=$(awk -v n="$n" '$2 == n { print $1; exit }' "$SCHED_BASE" 2>/dev/null)
      if [ -z "$want" ]; then SCHED_OK=0; why sched "baseline has no line for source $n"
      elif [ "$md5" != "$want" ]; then SCHED_OK=0; why sched "source $n changed since T_c: md5 $md5, baseline $want"; fi
    fi
    # a source that starts a listed tool (a listed unit's timer, for list-timers) is v1 work whatever the baseline says
    while IFS= read -r line; do
      case $line in \#*|'') continue;; esac
      for tool in $CRON_TOOLS $SCHED_PROGRAMS; do
        if [[ $line == *"$tool"* ]]; then SCHED_OK=0; why sched "source $n starts $tool: $line"; fi
      done
      if [ "$n" = list-timers ]; then
        for u in $USER_UNITS $SYSTEM_UNITS; do [[ " $line " == *" $u "* ]] && { SCHED_OK=0; why sched "source $n lists $u: $line"; }; done
      fi
    done <<< "$form"
  done
}
row_sched() {
  local u s ct line closed=1 any_enabled=0 tools
  for u in $USER_UNITS; do
    s=$(unit_state user "$u")
    case $s in disabled|masked|masked-runtime|not-found) ;; enabled) closed=0; any_enabled=1; why sched "user unit $u is enabled" ;; *) closed=0; why sched "user unit $u reads '$s'" ;; esac
  done
  for u in $SYSTEM_UNITS; do
    s=$(unit_state system "$u")
    case $s in disabled|masked|masked-runtime|not-found) ;; enabled) closed=0; any_enabled=1; why sched "system unit $u is enabled" ;; *) closed=0; why sched "system unit $u reads '$s'" ;; esac
  done
  sched_sources                                  # C-J1: the five world-readable sources against the baseline made at T_c
  [ "$SCHED_OK" = 1 ] || closed=0
  ct=$(printf '%s' "$SRC_CRONTAB_L")   # trailing newlines stripped, as the saved-crontab compare below expects
  if [ -r "$Q/CLOSED-V2.since" ]; then
    TC=$(head -1 "$Q/CLOSED-V2.since" 2>/dev/null </dev/null)
    [[ $TC =~ ^[0-9]{1,12}$ ]] || { closed=0; why sched "CLOSED-V2.since does not hold an epoch-seconds instant: '$TC'"; TC=""; }
  else closed=0; why sched "no CLOSED-V2.since (T_c)"; fi
  if [ "$closed" = 1 ]; then FENCE[sched]=closed
  elif [ ! -e "$Q/CLOSED-V2.since" ] && [ -e "$CRONTAB_SAVED" ] && [ "$ct" = "$(cat "$CRONTAB_SAVED" 2>/dev/null)" ] && [ "$any_enabled" = 1 ]; then FENCE[sched]=open
  else FENCE[sched]=half; fi
  # confirmation: no running process of a listed program (hits from scan_procs), and no start of a listed unit and no cron command
  # of a listed tool in the journal since T_c (a persisted instant: it survives this evaluator)
  local unreadable=0
  if [ -n "$TC" ]; then
    local j rc re="" b
    j=$(timeout -s KILL 60 journalctl --since "@$TC" --no-pager -o cat 2>&1 </dev/null; echo "rc=$?")
    rc=${j##*rc=}; j=${j%rc=*}
    if [ "$rc" != 0 ]; then unreadable=1; why sched "journalctl could not be read (rc $rc)"
    else
      [[ $j == *"not seeing messages from other users"* ]] && JBLIND=1
      for u in $USER_UNITS $SYSTEM_UNITS; do b=${u%.timer}; b=${b%.service}; re+="${re:+|}(Started|Starting) $b\\.(service|timer)( |\$)"; done
      for tools in $CRON_TOOLS; do re+="${re:+|}\\([A-Za-z0-9_.-]+\\) CMD \\(.*$tools"; done
      if [ -n "$re" ]; then
        line=$(grep -E -m 3 -- "$re" <<< "$j" | tr '\n' ';')
        [ -z "$line" ] || hit sched "journal since T_c=$TC: $line"
      fi
    fi
  else unreadable=1; why sched "no T_c: the journal since the close cannot be read"; fi
  why sched "note: residual (C-J1): a start by hand as root, or by a path none of the five sources lists, is not seen by the sched fence"
  [ "$JBLIND" = 0 ] || why sched "note: journal=own-uid-only (this uid cannot see root's CRON lines; crontab -l is the cron fence)"
  if [ -n "${HIT[sched]:-}" ]; then CONF[sched]=NOT-EMPTY; why sched "$(printf '%s' "${HIT[sched]}" | head -3 | tr '\n' ';')"
  elif [ "$unreadable" = 1 ]; then CONF[sched]=UNREADABLE
  else CONF[sched]=empty; fi
}

# ---- rows resident and routed ---------------------------------------------------------------------------------------------
row_resident() {
  FENCE[resident]=${FENCE[sched]}          # its starter's read-back: sched's cron lines (the worker's starter, units' (i1), is off h)
  if [ -n "${HIT[resident]:-}" ]; then CONF[resident]=NOT-EMPTY; why resident "$(printf '%s' "${HIT[resident]}" | head -3 | tr '\n' ';')"; else CONF[resident]=empty; fi
}
row_routed() {
  FENCE[routed]=offhost
  if [ -n "${HIT[routed]:-}" ]; then CONF[routed]=NOT-EMPTY; why routed "$(printf '%s' "${HIT[routed]}" | head -3 | tr '\n' ';')"; else CONF[routed]=empty; fi
}

v1q_main() {
  export LC_ALL=C
  local r bad="" local_rows=" queue offq accept sched resident "
  load_v2_ids
  # the listed programs, one row each; a name in two rows is a refused host (design 13.3.3: the lists are pairwise disjoint)
  snapshot_load "$SNAP" && register_programs offq "${SN_NAME[@]}"
  register_programs sched $SCHED_PROGRAMS
  register_programs resident $RESIDENT_PROGRAMS
  register_programs routed $ROUTED_PROGRAMS
  scan_procs
  read_docker
  [ "$DOCK_OK" != 1 ] || classify_containers
  row_queue; row_offq; row_units; row_accept; row_sched; row_resident; row_routed
  echo "v1-quiet 1 host=$(hostname 2>/dev/null) at=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  for r in "${ROWS[@]}"; do
    printf '%-8s fence=%s confirm=%s\n' "$r" "${FENCE[$r]}" "${CONF[$r]}"
    if [ "${CONF[$r]}" != empty ] || { [[ $local_rows == *" $r "* ]] && [ "${FENCE[$r]}" != closed ]; }; then bad+="${bad:+,}$r"; fi
  done
  for r in "${ROWS[@]}"; do [ -z "${WHY[$r]:-}" ] || printf '%s' "${WHY[$r]}"; done
  if [ -n "$overlap" ]; then bad+="${bad:+,}lists"; echo "  lists: a program is listed in two rows: $overlap"; fi
  if [ -z "$bad" ]; then echo "v1_quiet=true"; return 0; fi
  echo "v1_quiet=false rows: $bad"; return 1
}
v1q_main </dev/null
exit $?
