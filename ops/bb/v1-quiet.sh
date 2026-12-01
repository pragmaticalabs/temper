#!/usr/bin/env bash
# v1-quiet.sh -- the shell evaluator of the h-local rows of temper v2 design 13.2, restated by CTO ruling C-J4: is this host quiet of v1?
#
#   ssh <h> bash -s < ops/bb/v1-quiet.sh                  the read (as `aether`): reads only, writes nothing
#   ssh <h> bash -s -- --baseline < ops/bb/v1-quiet.sh    the writer (as `aether`, at T_c): writes the T_c baselines below with the
#                                                         same reads the read makes; refuses (exit 3, nothing written) when any of
#                                                         them already exists or any read cannot be made
#
# What a true read claims (C-J4): no entrance, key, process, unit or route exists that was not present and quiet at T_c. It does not
# claim "no v1 launch pattern seen": nothing here recognises v1 by the text of a launch (argv, option keys, slice names, file names).
# Each fence is a closed set read by EFFECT; the ENFORCER is the per-fence set comparison: a live record that is not in the fence's
# T_c baseline (anything new or changed) makes the row false and is named. A record gone since T_c is not a finding (it starts
# nothing), except a key file, whose absence is itself a record.
#   entrances  (C-J4.1) every REGULAR file, not only an executable (`bash <copy>` and `java -jar <copy>` run a file that is not one),
#              that aether owns or can write, under every directory aether can write (the roots, found by `find / -type d -writable
#              -prune`, /proc and /sys pruned), as `<dev:ino> <ctime> <mode> <size> <md5|-> <path>`: the identity is the metadata, the
#              md5 is read only for the files under ~/tools (ctime is kernel-set and aether cannot rewind it, so a rewrite in place
#              under an unchanged mode and size moves it; a symlink under ~/tools is a record of its link text). The walk is physical
#              (find -P) and follows a symlink by resolving its target and walking each resolved directory not already under a walked
#              one (a visited set of real paths), so a cycle, a /proc-like self-loop or a fan-out of links ends; a start point is
#              walked in parallel (V1Q_JOBS, at most 8) and the walk is bounded by V1Q_WALK_SECS (a walk that did not finish is
#              UNREADABLE); and any directory aether owns or can write that it can enter but not list is UNREADABLE. The five baseline
#              files of the sets below are the evaluator's own writes and are not entries
#   keys       the files sshd reads for aether: ~/.ssh/authorized_keys and ~/.ssh/authorized_keys2 (sshd's default AuthorizedKeysFile;
#              root's `sshd -T` is not readable as aether), md5-pinned, `absent` recorded as such
#   procs      every process whose /proc status Uid (real, effective, saved or fs) is aether's, by identity: the exe's dev:ino and the
#              dev:ino of every regular file it holds open (fd) or maps (maps) that aether owns or can write, plus every mapping of a
#              deleted file; never argv. The evaluator's own tree (its ancestors' pids and every descendant of its own pid) is
#              excluded by pid. And every user unit (types service socket timer path target scope slice) by name with its load,
#              active and sub state, every unit file's enablement, and the md5 of each file under ~/.config/systemd/user and
#              ~/.local/share/systemd/user
#   routes     every git repository under the roots by git's own test (a directory holding a HEAD file that `git --git-dir`
#              accepts, owned by or writable by aether; bare or not, no `.git` name), with every ref tip and HEAD
#   units      (confirmation; the fence is off h) the system daemon's containers, `<id> <state>` of `docker ps -a`; and every unit
#              directory under ~/.temper/jobs holding a `marker` also holds an `rc`
# The queue fence (directory locks, ticket listing) and C-J1's sched fence (five world-readable sources md5-pinned at T_c) stay as
# they were; their name and journal reads can only make sched false. offq keeps the closing act's snapshot (CLOSED-V2.noexec: listed
# files at md5 and after-mode) and adds the ~/tools closure: every regular file under ~/tools (any depth) is snapshot-listed or an
# entrance of the T_c baseline. C-J2's ClosedV2Scan is an advisory lint for authors, not a fence.
#
# Output, one line per row, `<row> fence=<closed|open|half|offhost> confirm=<empty|NOT-EMPTY|UNREADABLE|n/a>`, then indented
# `<row>: <reason>` lines, then `v1_quiet=<true|false> [rows: <rows>]`. Exit 0 true, 1 false. A local row is quiet when its fence
# reads closed and its confirmation empty or n/a; an offhost row (units: the controller's retireAt on bigboy; routed: the Mac's
# registry) when its confirmation is empty or n/a; the move script ANDs the off-host fences in. A read that cannot be made is
# UNREADABLE, never empty.
#
# Baselines (~/work/queue, mode 0444, first line `# v1-quiet baseline <name> v1 host=<h> at=<utc>`, then the records sorted):
# CLOSED-V2.entrances, .keys, .procs, .containers, .routes; CLOSED-V2.sched (C-J1's `<md5> <name>` lines) is written only when absent.
#
# Residuals, stated: root's sshd configuration (an AuthorizedKeysFile or AuthorizedKeysCommand set by root) is not read; a writable
# directory under a directory aether can enter but not list is not found; any change to ANY regular file of aether's under the roots
# after T_c (a log, a cache, a checkout's build output) reads not quiet and names the file: the set is every file, by the ruling, and a
# file written by a process that was running at T_c is that process's doing; a reboot renumbers a tmpfs's dev (a root on tmpfs: re-baseline);
# the baseline is one record per file (tens of millions of files: gigabytes, and the walk is the cost: see the timing); a root-owned file
# aether cannot write is not an entry; a new symlink to a file present at T_c under an unchanged identity adds no entry (only the file is
# an entry; under ~/tools offq names it); an entrance present and quiet at T_c and used later is seen
# only while it runs (procs); a library upgrade that deletes a file an allowed process maps reads not quiet until a re-baseline;
# processes of v2 that run as aether read not quiet; a process present at T_c whose identity cannot be read is allowed as that
# instance only (an exec inside it of an unreadable binary keeps it so; at T_c these are the user manager, (sd-pam) and ssh sessions'
# sshd, none of which aether can make exec its code); the baselines are aether's files, so a rewrite by aether is a re-baseline (the
# standing of CLOSED-V2.noexec); work started as root or as another uid is outside v1 (risk 15); the read is a poll (risk 15).
#
# Inputs (V1Q_* override the defaults; the tests use V1Q_PROC, V1Q_ROOTS, V1Q_SELF and PATH shims):
#   V1Q_WALK_SECS       the bound of the entrances walk, in seconds (default 1200)
#   V1Q_JOBS            start points walked at once (default the number of cpus, at most 8)
#   V1Q_SCRATCH         where the evaluator's private scratch directory is made (default $TMPDIR or /tmp; room for a few copies of the set)
#   V1Q_PROC            proc root (default /proc)
#   V1Q_ROOTS           the roots, space-separated (default: found by effect, as above)
#   V1Q_SELF            the pid whose tree is the evaluator's own (default $$)
#   V1Q_KEY_FILES       key files relative to HOME (default .ssh/authorized_keys .ssh/authorized_keys2)
#   V1Q_DOCKER_HOST     the system daemon (default unix:///var/run/docker.sock; always passed with -H, never the caller's DOCKER_HOST)
#   V1Q_USER_UNITS      sched's listed user timers             (default bb-co-gc.timer bb-co-gc-pressure.timer bb-probe-reap.timer)
#   V1Q_SYSTEM_UNITS    sched's listed system units            (default none; bigboy: bb-jdk-update.timer kiln.service)
#   V1Q_CRON_TOOLS      tools whose crontab lines are listed   (default bb-sockwatch)
#   V1Q_SCHED_PROGRAMS  programs the listed units run          (default bb-co-gc bb-probe-reap)
#   V1Q_CRONTAB_SAVED   the crontab saved at close, for sched's `open` read (default ~/work/crontab.pre-s0a)
# bash >= 4.4 (mapfile -d), GNU find (-fprintf)/xargs/stat/md5sum/timeout/comm/sort/sed (-z)/readlink (-z -e), git.

MODE=read
case $# in
  0) ;;
  1) [ "$1" = --baseline ] && MODE=write || { echo "usage: v1-quiet.sh [--baseline]" >&2; exit 2; } ;;
  *) echo "usage: v1-quiet.sh [--baseline]" >&2; exit 2 ;;
esac
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_OBJECT_DIRECTORY GIT_ALTERNATE_OBJECT_DIRECTORIES GIT_COMMON_DIR GIT_NAMESPACE
export LC_ALL=C

Q=$HOME/work/queue
TOOLS=$HOME/tools
PROC=${V1Q_PROC:-/proc}
SELF=${V1Q_SELF:-$$}
ME=$(id -u)
SYSDOCKER=${V1Q_DOCKER_HOST:-unix:///var/run/docker.sock}
KEY_FILES=${V1Q_KEY_FILES-.ssh/authorized_keys .ssh/authorized_keys2}
USER_UNITS=${V1Q_USER_UNITS-bb-co-gc.timer bb-co-gc-pressure.timer bb-probe-reap.timer}
SYSTEM_UNITS=${V1Q_SYSTEM_UNITS-}
CRON_TOOLS=${V1Q_CRON_TOOLS-bb-sockwatch}
SCHED_PROGRAMS=${V1Q_SCHED_PROGRAMS-bb-co-gc bb-probe-reap}
CRONTAB_SAVED=${V1Q_CRONTAB_SAVED:-$HOME/work/crontab.pre-s0a}
SETS="entrances keys procs containers routes"   # the C-J4 baselines, $Q/CLOSED-V2.<set>

ROWS=(queue offq sched entrances keys procs routes units routed)
declare -A FENCE CONF WHY HIT LIVE UNREAD LIVEFILE

why() { WHY[$1]+="  $1: $2"$'\n'; }
hit() { HIT[$1]+="$2"$'\n'; }
rec() { LIVE[$1]+="$2"$'\n'; }
unread() { UNREAD[$1]+="$2"$'\n'; }
md5_of() { local h; h=$(md5sum < "$1" 2>/dev/null) || return 1; h=${h%% *}; [[ $h =~ ^[0-9a-f]{32}$ ]] || return 1; printf '%s' "$h"; }
mine() { [ -w "$1" ] || [ "$(stat -L -c %u -- "$1" 2>/dev/null)" = "$ME" ]; }   # aether can write it or owns it ($ME, as the walk does, not -O: a test fakes `id`): aether could have placed or changed it

# ---- the roots and one walk: entrances, hidden directories, repository candidates ------------------------------------------
# C-J4.1: the entrance set is every REGULAR file (an interpreter runs a file that is not executable: `bash <copy>`) that aether owns or
# can write, under the roots, as `<dev:ino> <ctime> <mode> <size> <md5|-> <path>` (the identity is the first four fields and the path;
# md5 only for the files under ~/tools, `-` elsewhere: ctime is kernel-set, aether cannot rewind it, so a content change under an
# unchanged mode and size still moves it). The walk is physical (find -P, no symlink is followed by find) so it cannot loop; a symlink
# is followed by resolving its target (readlink -e) and walking each resolved directory (or taking each resolved file) not already
# under a walked one: a visited set of real paths, so a cycle, a self-loop or a fan-out of links costs one walk per directory.
# The cost is the walk: the tree is split into start points three levels down and walked V1Q_JOBS at a time; the whole walk is bounded
# by V1Q_WALK_SECS, and a walk that did not finish is UNREADABLE, never closed. Records go to files in a private scratch directory
# (excluded from every walk by its exact path), never into shell variables: a host has tens of millions of files.
declare -a ROOTS
declare -A GITCAND WALKED
SCR=""
WALK_SECS=${V1Q_WALK_SECS:-1200}
JOBS=${V1Q_JOBS:-$(nproc 2>/dev/null || echo 4)}
[[ $JOBS =~ ^[0-9]+$ ]] && [ "$JOBS" -ge 1 ] || JOBS=4
[ "$JOBS" -le 8 ] || JOBS=8
scratch_init() {
  SCR=$(mktemp -d "${V1Q_SCRATCH:-${TMPDIR:-/tmp}}/v1q.XXXXXX" 2>/dev/null) || { SCR=""; return 1; }
  trap '[ -n "$SCR" ] && rm -rf -- "$SCR"' EXIT
  trap 'exit 130' INT TERM HUP
}
find_roots() {
  if [ -n "${V1Q_ROOTS+x}" ]; then read -r -a ROOTS <<< "$V1Q_ROOTS"
  else
    local out
    out=$(timeout -s KILL 600 find / \( -path /proc -o -path /sys \) -prune -o -type d -writable -print -prune 2>/dev/null </dev/null; echo "rc=$?")
    case ${out##*rc=} in 0|1) ;; *) return 1 ;; esac
    mapfile -t ROOTS <<< "${out%rc=*}"
  fi
  local -a r=(); local x y; for x in "${ROOTS[@]}"; do [ -n "$x" ] || continue; y=$(readlink -f -- "$x" 2>/dev/null) && [ -n "$y" ] && r+=("$y"); done
  ROOTS=("${r[@]}")
  [ "${#ROOTS[@]}" -gt 0 ]
}
# walk_expr <out prefix>: EXPR = the find expression that records one start point's tree: .F regular files, .L symlinks, .D directories
# that can be entered but not listed, .H candidate repository directories, .U every directory with its depth (when V1Q_W_UNITS=1).
# Reads V1Q_W_ME, V1Q_W_PRUNE (paths, one per line: never walked) and V1Q_W_EXCL (paths, one per line: not recorded as files).
walk_expr() {
  local o=$1 p
  local -a pr=() ex=()
  while IFS= read -r p; do
    [ -n "$p" ] || continue
    p=${p//\\/\\\\}; p=${p//\*/\\*}; p=${p//\?/\\?}; p=${p//\[/\\[}
    pr+=(-o -path "$p")
  done <<< "$V1Q_W_PRUNE"
  while IFS= read -r p; do
    [ -n "$p" ] || continue
    p=${p//\\/\\\\}; p=${p//\*/\\*}; p=${p//\?/\\?}; p=${p//\[/\\[}
    [ "${#ex[@]}" -gt 0 ] && ex+=(-o)
    ex+=(-path "$p")
  done <<< "$V1Q_W_EXCL"
  EXPR=( \( -path /proc -o -path /sys "${pr[@]}" \) -prune -o )
  [ "${V1Q_W_UNITS:-0}" = 1 ] && EXPR+=( \( -type d -fprintf "$o.U" '%d %p\0' -false \) -o )
  EXPR+=( \( \( -type f -o -type l \) -name HEAD -fprintf "$o.H" '%h\0' -false \) -o )
  if [ "${#ex[@]}" -gt 0 ]; then
    EXPR+=( \( -type f \( -user "$V1Q_W_ME" -o -writable \) ! \( "${ex[@]}" \) -fprintf "$o.F" '%D:%i %C@ %m %s - %p\0' \) -o )
  else
    EXPR+=( \( -type f \( -user "$V1Q_W_ME" -o -writable \) -fprintf "$o.F" '%D:%i %C@ %m %s - %p\0' \) -o )
  fi
  EXPR+=( \( -type l -fprintf "$o.L" '%p\0' \) -o
          \( -type d \( -user "$V1Q_W_ME" -o -writable \) -executable ! -readable -fprintf "$o.D" '%p\0' \) )
}
export -f walk_expr
# walk_round <n> <start points...>: record each start point's tree into $SCR/r<n>.*; the shallow part (three levels) in this
# process, the directories at the third level in parallel; rc 0 when finished, 1 when not
walk_round() {
  local n=$1; shift
  local left=$(( WALK_SECS - SECONDS )) rc
  [ "$left" -gt 0 ] || return 1
  local -a EXPR
  export V1Q_W_ME=$ME V1Q_W_UNITS=1
  walk_expr "$SCR/r$n.a"
  timeout -s KILL "$left" find -P "$@" -maxdepth 3 "${EXPR[@]}" 2>/dev/null </dev/null; rc=$?
  case $rc in 0|1) ;; *) return 1 ;; esac
  find "$SCR" -maxdepth 1 -name "r$n.a.U" -exec cat {} + 2>/dev/null | sed -z -n 's/^3 //p' > "$SCR/r$n.units"
  left=$(( WALK_SECS - SECONDS )); [ "$left" -gt 0 ] || return 1
  export V1Q_W_UNITS=0 V1Q_W_OUT="$SCR/r$n.u"
  timeout -s KILL "$left" xargs -0 -r -n 1 -P "$JOBS" bash -c 'walk_expr "$V1Q_W_OUT.$$.$RANDOM$RANDOM"; exec find -P "$1" "${EXPR[@]}" 2>/dev/null </dev/null' _ < "$SCR/r$n.units" 2>/dev/null; rc=$?
  case $rc in 0|123) return 0 ;; *) return 1 ;; esac
}
under() {   # under <path> <dir>: the path is the dir or below it
  [ "$1" = "$2" ] || [[ $1 == "$2"/* ]]
}
covered() {   # covered <path>: the path is a walked directory, or below one
  local a=$1
  while [ -n "$a" ]; do [ -n "${WALKED[$a]:-}" ] && return 0; a=${a%/*}; done
  return 1
}
record_tools() {   # record_tools: every file and symlink under ~/tools (any owner) as a record; md5 of a file, md5 of a link's text
  [ -d "$TOOLS_REAL" ] || return 0
  local t y r a b c d p h
  while IFS= read -r -d '' t; do
    y=${t%% *}; r=${t#* }; a=${r%% *}; r=${r#* }; b=${r%% *}; r=${r#* }; c=${r%% *}; r=${r#* }; d=${r%% *}; p=${r#* }
    case $y in
      f) if h=$(md5_of "$p"); then printf '%s %s %s %s %s %s\0' "$a" "$b" "$c" "$d" "$h" "$p" >> "$SCR/tools.F"
         else unread entrances "a file under ~/tools cannot be read: $p"; fi ;;
      l) h=$(readlink -- "$p" 2>/dev/null | md5sum | cut -c1-32)
         printf '%s %s %s %s l%s %s\0' "$a" "$b" "$c" "$d" "$h" "$p" >> "$SCR/tools.F" ;;
    esac
  done < <(find -P "$TOOLS_REAL" \( -type f -o -type l \) \( -user "$ME" -o -writable \) -printf '%y %D:%i %C@ %m %s %p\0' 2>/dev/null </dev/null)
}
walk() {
  local t n=0 round=0 d p
  if [ -z "$SCR" ]; then
    unread entrances "no scratch directory could be made (V1Q_SCRATCH, TMPDIR or /tmp)"; unread routes "no scratch directory could be made"; return
  fi
  if ! find_roots; then unread entrances "the writable roots could not be found"; unread routes "the writable roots could not be found"; return; fi
  TOOLS_REAL=$(readlink -f -- "$TOOLS" 2>/dev/null) || TOOLS_REAL=""
  local q=$Q qr; qr=$(readlink -f -- "$Q" 2>/dev/null) || qr=$Q
  local -a todo=("${ROOTS[@]}") next tg
  local excl="" s
  for s in $SETS; do excl+="$q/CLOSED-V2.$s"$'\n'"$qr/CLOSED-V2.$s"$'\n'; done
  export V1Q_W_PRUNE="$SCR"$'\n'"$TOOLS_REAL"$'\n'"$PROC"
  export V1Q_W_EXCL=${excl%$'\n'}
  for d in "${ROOTS[@]}"; do WALKED[$d]=1; done
  [ -z "$TOOLS_REAL" ] || WALKED[$TOOLS_REAL]=1
  record_tools
  while [ "${#todo[@]}" -gt 0 ]; do
    round=$((round + 1))
    if ! walk_round "$round" "${todo[@]}"; then
      unread entrances "the walk of the roots did not finish (V1Q_WALK_SECS=$WALK_SECS)"; unread routes "the walk of the roots did not finish"; return
    fi
    next=()
    mapfile -d '' -t tg < <(find "$SCR" -maxdepth 1 -name "r$round.*.L" -exec cat {} + 2>/dev/null | xargs -0 -r readlink -z -e -- 2>/dev/null | sort -zu)
    for t in "${tg[@]}"; do
      [ -n "$t" ] || continue
      under "$t" /proc && continue; under "$t" /sys && continue; under "$t" "$SCR" && continue; under "$t" "$PROC" && continue
      covered "$t" && continue
      if [ -d "$t" ] || [ -f "$t" ]; then WALKED[$t]=1; next+=("$t"); fi
    done
    todo=("${next[@]}")
  done
  find "$SCR" -maxdepth 1 \( -name 'r*.F' -o -name 'tools.F' \) -exec cat {} + 2>/dev/null | tr '\0' '\n' | sort -u -S 1G -T "$SCR" > "$SCR/entrances.live"
  LIVEFILE[entrances]=$SCR/entrances.live
  while IFS= read -r -d '' t; do unread entrances "a directory aether controls can be entered but not listed: $t"; done < <(find "$SCR" -maxdepth 1 -name 'r*.D' -exec cat {} + 2>/dev/null | sort -zu)
  while IFS= read -r -d '' t; do GITCAND[$t]=1; done < <(find "$SCR" -maxdepth 1 -name 'r*.H' -exec cat {} + 2>/dev/null | sort -zu)
}

# ---- keys ------------------------------------------------------------------------------------------------------------------
collect_keys() {
  local k p h
  for k in $KEY_FILES; do
    p=$HOME/$k
    if [ -e "$p" ] || [ -L "$p" ]; then
      if h=$(md5_of "$p"); then rec keys "$h $(printf '%q' "$p")"; else unread keys "$(printf '%q' "$p") cannot be read"; fi
    else rec keys "absent $(printf '%q' "$p")"; fi
  done
}

# ---- procs: processes by identity, user units by name ----------------------------------------------------------------------
declare -A PARENT EXCL
in_own_tree() {   # in_own_tree <pid>: the evaluator's own pid, one of its ancestors, or a descendant of its own pid
  local p=$1 n=0
  [ -z "${EXCL[$p]:-}" ] || return 0
  while [ -n "$p" ] && [ "$p" != 0 ] && [ "$n" -lt 4096 ]; do
    [ "$p" != "$SELF" ] || return 0
    p=${PARENT[$p]:-}; n=$((n + 1))
  done
  return 1
}
identity() {   # identity <proc dir>: `exe=<dev:ino> held=<sorted dev:ino list>` on stdout; rc 1 when it cannot be read
  local d=$1 exe f id maps a b c dev ino path
  local -a held=()
  exe=$(stat -L -c '%d:%i' "$d/exe" 2>/dev/null) || return 1
  [ -r "$d/fd" ] && [ -x "$d/fd" ] || return 1
  for f in "$d"/fd/*; do
    [ -f "$f" ] || continue
    mine "$f" || continue
    id=$(stat -L -c '%d:%i' "$f" 2>/dev/null) && held+=("$id")
  done
  { maps=$(<"$d/maps"); } 2>/dev/null || return 1
  while read -r a b c dev ino path; do
    [ -n "$ino" ] && [ "$ino" != 0 ] || continue
    case $path in
      *' (deleted)') held+=("map:$dev:$ino:deleted") ;;
      /*) ! mine "$path" || held+=("map:$dev:$ino") ;;
    esac
  done <<< "$maps"
  printf 'exe=%s held=%s' "$exe" "$( [ "${#held[@]}" -eq 0 ] || printf '%s\n' "${held[@]}" | sort -u | paste -sd, -)"
}
# instance <proc dir>: a process whose exe, fd or maps aether cannot read (not dumpable: the user manager, (sd-pam), an ssh session's
# sshd) is identified as that one instance: boot id, pid and start time (/proc/<pid>/stat field 22, world-readable). Only the very
# process present at T_c matches; a new one, or any process after a reboot, does not.
BOOT=""
instance() {
  local d=$1 st; local -a f
  { st=$(<"$d/stat"); } 2>/dev/null || return 1
  read -r -a f <<< "${st##*) }"
  [[ ${f[19]:-} =~ ^[0-9]+$ && -n $BOOT ]] || return 1
  printf 'instance boot=%s pid=%s start=%s' "$BOOT" "${d##*/}" "${f[19]}"
}
collect_procs() {
  { BOOT=$(<"$PROC/sys/kernel/random/boot_id"); } 2>/dev/null || BOOT=""
  local d pid st k a b c e uid state p n id
  local -a scope=()
  for d in "$PROC"/[0-9]*; do
    pid=${d##*/}; [[ $pid =~ ^[0-9]+$ ]] || continue
    { st=$(<"$d/status"); } 2>/dev/null || continue
    uid=""; state=""
    while IFS=$'\t' read -r k a b c e; do
      case $k in Uid:) uid=" $a $b $c $e " ;; PPid:) PARENT[$pid]=$a ;; State:) state=${a%% *} ;; esac
    done <<< "$st"
    [ "$state" != Z ] || continue
    [[ $uid == *" $ME "* ]] && scope+=("$pid")
  done
  p=$SELF; n=0
  while [ -n "$p" ] && [ "$p" != 0 ] && [ "$n" -lt 4096 ]; do EXCL[$p]=1; p=${PARENT[$p]:-}; n=$((n + 1)); done
  for pid in "${scope[@]}"; do
    in_own_tree "$pid" && continue
    if id=$(identity "$PROC/$pid") || id=$(instance "$PROC/$pid"); then rec procs "proc $id"
    elif [ -e "$PROC/$pid/status" ]; then unread procs "pid $pid: neither its identity (exe, fd, maps) nor its start time can be read"; fi
  done
  [ -n "${XDG_RUNTIME_DIR:-}" ] || export XDG_RUNTIME_DIR=/run/user/$ME
  local types=service,socket,timer,path,target,scope,slice out f h
  out=$(timeout -s KILL 30 systemctl --user list-units --all --full --plain --no-legend --no-pager --type=$types 2>/dev/null </dev/null; echo "rc=$?")
  if [ "${out##*rc=}" = 0 ]; then
    while read -r a b c e _; do [ -z "$a" ] || rec procs "unit $a $b $c $e"; done <<< "${out%rc=*}"
  else unread procs "systemctl --user list-units could not be read"; fi
  out=$(timeout -s KILL 30 systemctl --user list-unit-files --full --no-legend --no-pager --type=$types 2>/dev/null </dev/null; echo "rc=$?")
  if [ "${out##*rc=}" = 0 ]; then
    while read -r a b _; do [ -z "$a" ] || rec procs "unitfile $a $b"; done <<< "${out%rc=*}"
  else unread procs "systemctl --user list-unit-files could not be read"; fi
  for d in "$HOME/.config/systemd/user" "$HOME/.local/share/systemd/user"; do
    [ -e "$d" ] || continue
    while IFS= read -r -d '' f; do
      if h=$(md5_of "$f"); then rec procs "unitsrc $h $(printf '%q' "$f")"; else unread procs "unit file $(printf '%q' "$f") cannot be read"; fi
    done < <(find -L "$d" -type f -print0 2>/dev/null </dev/null)
  done
}

# ---- routes: repositories by git's own test ------------------------------------------------------------------------------
collect_routes() {   # the records stream to a file: appending each ref to one bash string is quadratic (a host with 1.8k repositories never finished)
  local g q out head a
  [ -n "$SCR" ] || return 0
  {
    for g in "${!GITCAND[@]}"; do
      mine "$g" || continue
      git -c safe.directory='*' --git-dir="$g" rev-parse --git-dir >/dev/null 2>&1 </dev/null || continue
      q=$(printf '%q' "$g")
      out=$(git -c safe.directory='*' --git-dir="$g" for-each-ref --format='%(refname) %(objectname)' 2>/dev/null </dev/null; echo "rc=$?")
      if [ "${out##*rc=}" != 0 ]; then unread routes "the refs of $q cannot be read"; continue; fi
      while IFS= read -r a; do [ -z "$a" ] || printf '%s\n' "$q $a"; done <<< "${out%rc=*}"
      head=$(git -c safe.directory='*' --git-dir="$g" rev-parse -q --verify HEAD 2>/dev/null </dev/null) || head=-
      printf '%s\n' "$q HEAD $head"
    done
  } > "$SCR/routes.raw"
  sort -u -S 1G -T "$SCR" "$SCR/routes.raw" > "$SCR/routes.live" && LIVEFILE[routes]=$SCR/routes.live
}

# ---- units' confirmation: the system daemon's containers ---------------------------------------------------------------------
collect_containers() {
  local out
  out=$(timeout -s KILL 30 docker -H "$SYSDOCKER" ps -a --no-trunc --format '{{.ID}} {{.State}}' 2>/dev/null </dev/null; echo "rc=$?")
  if [ "${out##*rc=}" != 0 ]; then unread containers "docker on $SYSDOCKER could not be read"; return; fi
  local l; while IFS= read -r l; do [ -z "$l" ] || rec containers "$l"; done <<< "${out%rc=*}"
}

# ---- the enforcer: a live set against its T_c baseline ---------------------------------------------------------------------
base_ok() {   # base_ok <set>: the baseline exists, is readable and carries its header
  local b=$Q/CLOSED-V2.$1 l
  [ -r "$b" ] || return 1
  IFS= read -r l < "$b" || return 1
  [[ $l == "# v1-quiet baseline $1 v1 "* ]]
}
NEWF=""
NEWN=0
set_new() {   # set_new <set>: NEWF = a file of the live records not in the baseline, NEWN = how many (the live records are a file for the walk's set)
  local live=${LIVEFILE[$1]:-}
  [ -n "$SCR" ] || return 1
  NEWF=$SCR/new.$1
  if [ -z "$live" ]; then live=$SCR/live.$1; printf '%s' "${LIVE[$1]:-}" | sort -u > "$live"; fi
  tail -n +2 "$Q/CLOSED-V2.$1" | sort -u -S 1G -T "$SCR" | comm -13 - "$live" > "$NEWF"
  NEWN=$(wc -l < "$NEWF")
}
set_row() {   # set_row <row> <set>: fence closed iff every live record is in the baseline; confirm UNREADABLE iff a read failed
  local row=$1 s=$2 l
  if ! base_ok "$s"; then FENCE[$row]=half; why "$row" "no readable baseline $Q/CLOSED-V2.$s with its header: the fence cannot be closed"
  elif ! set_new "$s"; then FENCE[$row]=half; why "$row" "no scratch directory: the live set cannot be compared"
  else
    if [ "$NEWN" = 0 ]; then FENCE[$row]=closed
    else
      FENCE[$row]=half
      while IFS= read -r l; do why "$row" "new or changed since T_c: $l"; done < <(head -n 5 "$NEWF")
      [ "$NEWN" -le 5 ] || why "$row" "... $((NEWN - 5)) more"
    fi
  fi
  if [ -n "${UNREAD[$s]:-}" ]; then CONF[$row]=UNREADABLE; while IFS= read -r l; do [ -z "$l" ] || why "$row" "$l"; done <<< "${UNREAD[$s]}"
  else CONF[$row]=empty; fi
}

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
# tools_state <names...>: md5 and mode of those files under ~/tools into NOW_MD5 / NOW_MODE
declare -A NOW_MD5 NOW_MODE
tools_state() {
  NOW_MD5=(); NOW_MODE=()
  [ "$#" -gt 0 ] || return 0
  local s n
  while read -r s n; do NOW_MD5[$n]=$s; done < <(cd "$TOOLS" 2>/dev/null && md5sum -- "$@" 2>/dev/null </dev/null | sed 's/^\([0-9a-f]*\)  /\1 /')
  while read -r s n; do NOW_MODE[$n]=$s; done < <(cd "$TOOLS" 2>/dev/null && stat -L -c '%a %n' -- "$@" 2>/dev/null </dev/null)
}
# offq_listing_equals_snapshot: the fence read: every listed file at its recorded md5 and after-mode, and the ~/tools closure (every
# regular file under ~/tools, any depth, symlinks followed, is a listed file or an entrance of the T_c baseline: an install after
# T_c changes an entrance's record, which the entrances row names; a non-executable file put there after T_c is named here)
offq_listing_equals_snapshot() {
  local i n want bad=0 p q l
  snapshot_load "$SNAP" || { why offq "snapshot $SNAP is absent, unreadable, empty or malformed"; return 1; }
  tools_state "${SN_NAME[@]}"
  declare -A listed known
  for i in "${!SN_NAME[@]}"; do
    n=${SN_NAME[i]}; listed[$TOOLS/$n]=1
    if [ -z "${NOW_MD5[$n]:-}" ]; then why offq "listed file missing: $n"; bad=1; continue; fi
    [ "${NOW_MD5[$n]}" = "${SN_MD5[i]}" ] || { why offq "md5 differs from the snapshot: $n"; bad=1; }
    printf -v want '%o' $(( 8#${SN_MODE[i]} & ~8#111 ))
    [ "${NOW_MODE[$n]}" = "$want" ] || { why offq "mode of $n is ${NOW_MODE[$n]}, the snapshot's after-mode is $want"; bad=1; }
  done
  if ! base_ok entrances; then why offq "no entrances baseline: the ~/tools closure cannot be read"; return 1; fi
  if [ -d "$TOOLS_REAL" ]; then
    local k
    for i in "${!SN_NAME[@]}"; do listed[$TOOLS_REAL/${SN_NAME[i]}]=1; done
    while IFS= read -r l; do k=$l; for i in 1 2 3 4 5; do k=${k#* }; done; known["$k"]=1; done < <(grep -aF -- " $TOOLS_REAL/" "$Q/CLOSED-V2.entrances" 2>/dev/null </dev/null)
    while IFS= read -r -d '' p; do
      [ -z "${listed["$p"]:-}" ] || continue
      [ -n "${known["$p"]:-}" ] || { why offq "a file under ~/tools that is neither listed in the snapshot nor an entrance at T_c: $p"; bad=1; }
    done < <(find -P "$TOOLS_REAL" \( -type f -o -type l \) -print0 2>/dev/null </dev/null)
  fi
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
row_offq() {   # its in-flight read is procs' (any process not present at T_c), so it has no confirmation of its own
  if offq_listing_equals_snapshot; then FENCE[offq]=closed
  elif offq_open; then FENCE[offq]=open
  else FENCE[offq]=half; fi
  CONF[offq]=n/a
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
  # confirmation (a running process of any program is procs'): no start of a listed unit and no cron command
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

# ---- rows units and routed: their fences are off h ---------------------------------------------------------------------------
row_units() {
  FENCE[units]=offhost
  local m bad="" d l
  while IFS= read -r m; do
    [ -n "$m" ] || continue
    d=${m%/*}
    [ -e "$d/rc" ] || bad+="$d "
  done < <(find -H "$HOME/.temper/jobs" -type f -name marker -path '*/.temper/marker' 2>/dev/null </dev/null)
  [ -z "$bad" ] || hit units "unit directory with a marker and no rc: $bad"
  if [ -n "${UNREAD[containers]:-}" ]; then CONF[units]=UNREADABLE; why units "${UNREAD[containers]%$'\n'}"; return; fi
  if ! base_ok containers; then CONF[units]=UNREADABLE; why units "no readable baseline $Q/CLOSED-V2.containers with its header"; return; fi
  set_new containers
  while IFS= read -r l; do [ -z "$l" ] || hit units "container new or changed since T_c: $l"; done < "$NEWF"
  if [ -n "${HIT[units]:-}" ]; then CONF[units]=NOT-EMPTY; why units "$(printf '%s' "${HIT[units]}" | head -5 | tr '\n' ';')"; else CONF[units]=empty; fi
}
row_routed() { FENCE[routed]=offhost; CONF[routed]=n/a; }   # the registry is the Mac's; a push or a checkout shows in routes and procs
row_keys() {
  set_row keys keys
  if [ -e "$HOME/temper-acceptance" ]; then FENCE[keys]=half; why keys "$HOME/temper-acceptance exists (the fast path: the host tier may be installed)"; fi
}

collect_all() { scratch_init; walk; collect_keys; collect_procs; collect_routes; collect_containers; }

# ---- the writer: the baselines at T_c, by the same reads ---------------------------------------------------------------------
v1q_write() {
  local s refused=0 f host at n form frc
  [ -d "$Q" ] || { echo "v1-quiet --baseline: refused: $Q does not exist"; return 3; }
  for s in $SETS; do [ ! -e "$Q/CLOSED-V2.$s" ] || { echo "v1-quiet --baseline: refused: $Q/CLOSED-V2.$s exists (a baseline is written once, at T_c)"; refused=1; }; done
  [ "$refused" = 0 ] || return 3
  # the sched baseline, when C-J1 left none, is written BEFORE the walk: a file the writer adds after the walk would read as a new entrance
  local sched_form="" wrote_sched=0
  if [ ! -e "$SCHED_BASE" ]; then
    for n in $SCHED_SOURCES; do
      form=$(src_form $n; echo "rc=$?"); frc=${form##*rc=}; form=${form%rc=*}
      if [ "$frc" != 0 ]; then echo "v1-quiet --baseline: refused: sched source $n could not be read"; refused=1; continue; fi
      sched_form+="$(printf '%s' "$form" | md5sum | cut -c1-32) $n"$'\n'
    done
    [ "$refused" = 0 ] || return 3
    printf '%s' "$sched_form" > "$SCHED_BASE.tmp.$$" && chmod 0444 "$SCHED_BASE.tmp.$$" && mv "$SCHED_BASE.tmp.$$" "$SCHED_BASE" \
      || { echo "v1-quiet --baseline: could not write $SCHED_BASE"; rm -f "$SCHED_BASE.tmp.$$"; return 1; }
    wrote_sched=1
  fi
  collect_all
  for s in $SETS; do [ -z "${UNREAD[$s]:-}" ] || { printf '%s' "${UNREAD[$s]}" | sed "s/^/v1-quiet --baseline: refused: $s: /"; refused=1; }; done
  if [ "$refused" != 0 ]; then [ "$wrote_sched" = 0 ] || rm -f "$SCHED_BASE"; return 3; fi
  host=$(hostname 2>/dev/null); at=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  for s in $SETS; do
    f=$Q/CLOSED-V2.$s
    { echo "# v1-quiet baseline $s v1 host=$host at=$at"; if [ -n "${LIVEFILE[$s]:-}" ]; then cat "${LIVEFILE[$s]}"; else printf '%s' "${LIVE[$s]:-}" | sort -u; fi; } > "$f.tmp.$$" && chmod 0444 "$f.tmp.$$" && mv "$f.tmp.$$" "$f" \
      || { echo "v1-quiet --baseline: could not write $f"; rm -f "$f.tmp.$$"; return 1; }
    echo "wrote $f: $(($(wc -l < "$f") - 1)) records"
  done
  if [ "$wrote_sched" = 1 ]; then echo "wrote $SCHED_BASE"; else echo "kept $SCHED_BASE (C-J1's, written at T_c)"; fi
  echo "the T_c allow-sets (procs, containers):"
  tail -n +2 "$Q/CLOSED-V2.procs" | sed 's/^/  /'
  tail -n +2 "$Q/CLOSED-V2.containers" | sed 's/^/  /'
  return 0
}

v1q_main() {
  local r bad="" local_rows=" queue offq sched entrances keys procs routes "
  if [ "$MODE" = write ]; then v1q_write; return; fi
  collect_all
  row_queue; row_offq; row_sched
  set_row entrances entrances; row_keys; set_row procs procs; set_row routes routes
  row_units; row_routed
  echo "v1-quiet 2 host=$(hostname 2>/dev/null) at=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  for r in "${ROWS[@]}"; do
    printf '%-9s fence=%s confirm=%s\n' "$r" "${FENCE[$r]}" "${CONF[$r]}"
    case ${CONF[$r]} in empty|n/a) ;; *) bad+="${bad:+,}$r"; continue ;; esac
    if [[ $local_rows == *" $r "* ]] && [ "${FENCE[$r]}" != closed ]; then bad+="${bad:+,}$r"; fi
  done
  for r in "${ROWS[@]}"; do [ -z "${WHY[$r]:-}" ] || printf '%s' "${WHY[$r]}"; done
  if [ -z "$bad" ]; then echo "v1_quiet=true"; return 0; fi
  echo "v1_quiet=false rows: $bad"; return 1
}
v1q_main </dev/null
exit $?
