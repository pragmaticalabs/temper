#!/usr/bin/env bash
# Shared by v1-stop and temper-rollback (sourced, never run; the caller sets HERE to its own directory first). Bash + awk only.
#
# C-BB-AETHER-HUMAN: aether is the owner's own login account. Step 2 stops and disables v1 and touches nothing of the account: no
# lock, shell, expiry, linger, group or process. The one write under ~aether is the enable links of the five user units, made by
# aether's own user manager when the unit is disabled (and restored by the rollback).
#
# Every read goes through ops/v2/lib/root-io (C-ROOT-IO): files by `read` (rd, rdc), host commands by `host-read` (hr, hrs), which says
# read / absent / unreadable; an unreadable or refused read REFUSES (exit 1, nothing changed), it never collapses into "nothing there". The
# record is written by root-io too. Acts (stop, disable, docker stop...) go through `act <id> cmd...`: DRY prints, live runs and a failure is RED.
# Exit codes: 0 done, 1 REFUSE (nothing was changed), 2 RED (state was or may have been changed; the rollback line is printed).
# Test seam: CUTOVER_ANCHOR + CUTOVER_SEAM_UID turn on root-io's own seam (root-io refuses it for uid 0); CUTOVER_ROOT is the fake root,
# CUTOVER_BIN the directory of the fake host tools. Without them the host's own `/` and /usr/bin are used.
LC_ALL=C; export LC_ALL
AETHER=aether
TEMPER=temper # the account whose user manager holds the v2 agent (design 0); temper-rollback only
ANCHOR=${CUTOVER_ANCHOR:-}
R=${CUTOVER_ROOT:-/}
BIN=${CUTOVER_BIN:-/usr/bin}
ROOT_IO=${HERE%/*}/lib/root-io
REC_DIR=/var/lib/temper-cutover
REC=$REC_DIR/v1-record
WAIT=${CUTOVER_WAIT:-1}
LIVE=0 CENSUS=0 TIP=
SYS_SET=() USER_SET=() CT_SET=()
TRIG_SYS=() TRIG_USER=() TRIG_ACT= # the services the listed timers start (stop-only, never recorded)
ROLLBACK_LINE=
OUT= WANTED= PROPS= MEM= STATE= REC_TEXT= PROCS= V1_DIRS= CT_ALL= CST=
ACTING=0 # 1 from the first act on: a read that fails after that is RED (state may have changed), before it REFUSE (nothing changed)

refuse() { echo "REFUSE: $*" >&2; exit 1; }
red() { echo "RED: $*" >&2; [ -z "$ROLLBACK_LINE" ] || echo "restore with: $ROLLBACK_LINE" >&2; exit 2; }
# bail <what>: a read that did not answer; REFUSE before the first act, RED after it
bail() { if [ $ACTING = 1 ]; then red "$*"; else refuse "$*"; fi; }

# The awk programs, each on ONE line (the root-io gate reads a script line by line, and a program that spans lines looks like a file read):
PROPS_AWK='BEGIN { RS = ""; FS = "\n"; split(want, w, "\n") } { u = ""; ufs = ""; as = ""; trg = ""; ex = ""; wd = ""; for (i = 1; i <= NF; i++) { p = index($i, "="); k = substr($i, 1, p - 1); v = substr($i, p + 1); if (k == "User") u = v; else if (k == "UnitFileState") ufs = v; else if (k == "ActiveState") as = v; else if (k == "Triggers") trg = v; else if (k == "WorkingDirectory") wd = v; else if (k == "ExecStart") { if (match(v, /path=[^ ;]*/)) ex = substr(v, RSTART + 5, RLENGTH - 5) } } print w[NR] "|" ufs "|" as "|" u "|" trg "|" ex "|" wd }'
MEMBERS_AWK='function runs(u) { return u != "" && index(who, " " u " ") > 0 } { n[NR] = $1; ufs[$1] = $2; as[$1] = $3; usr[$1] = $4; trg[$1] = $5 } END { for (i = 1; i <= NR; i++) { x = n[i]; m = runs(usr[x]); if (!m && x ~ /\.(timer|socket|path)$/) { t = trg[x]; if (t == "") { t = x; sub(/\.[a-z]+$/, ".service", t) }; k = split(t, ts, " "); for (j = 1; j <= k; j++) if (runs(usr[ts[j]])) m = 1 }; print x "|" ufs[x] "|" as[x] "|" (m ? 1 : 0) } }'
DIRS_AWK='function under(d) { return d != "" && index(d, h "/") == 1 } { x = $6; sub(/\/[^\/]*$/, "", x); if (under(x)) print x; if (under($7)) print $7 }'
PROCS_AWK='BEGIN { n = split(dirs, d, "\n") } { for (i = 2; i <= NF; i++) for (j = 1; j <= n; j++) if (d[j] != "" && ($i == d[j] || index($i, d[j] "/") == 1)) { print "process from a v1 directory: " $0; next } }'
FINAL_AWK='$1 == "unit" { if ($4 == "enabled" || $4 == "enabled-runtime" || $5 == "active" || $5 == "activating" || $5 == "reloading") print "unit still on: " $0 } $1 == "container" { if ($3 == "running" || $3 == "restarting" || $3 == "paused" || ($3 != "absent" && $4 != "no")) print "container still on: " $0 }'
TRIG_AWK='BEGIN { n = split(m, a, "\n"); for (i = 1; i <= n; i++) if (a[i] ~ /\.timer$/) want[a[i]] = 1 } ($1 in want) { k = split($5, ts, " "); for (j = 1; j <= k; j++) print ts[j] }'
NL='
'

# the root-io options every call carries: the seam (tests only) and the chain of this script, this lib and every list is trusted (item 5)
RIO_BASE=(); [ -z "$ANCHOR" ] || RIO_BASE=(--seam-anchor "$ANCHOR" --seam-uid "${CUTOVER_SEAM_UID:-0}")
RIO_TRUST=(--trust "$HERE/${0##*/}" --trust "$HERE/cutover-lib.sh" --trust "$HERE/v1-units" --trust "$HERE/v2-units" --trust "$HERE/v1-cli-path")

# rio_fail <what> <rc>: a read that is neither read nor absent REFUSES, with root-io's own line
rio_fail() { bail "cannot read $1 (root-io rc $2): $OUT"; }

# rd <host-path>: OUT = the file's text; 0 read, 1 absent; unreadable, refused (an untrusted chain) or anything else REFUSES
rd() {
  local rc
  if OUT=$("$ROOT_IO" "${RIO_BASE[@]}" --root "$R" "${RIO_TRUST[@]}" read "$1" 2>&1); then return 0; else rc=$?; fi
  [ "$rc" != 10 ] || { OUT=; return 1; }
  rio_fail "$1" "$rc"
}
# rdc <code-path>: the same for a file of the scripts' own tree (a list), read from the real root (the seam anchor in tests)
rdc() {
  local rc p=${1#"$ANCHOR"}
  if OUT=$("$ROOT_IO" "${RIO_BASE[@]}" --root "${ANCHOR:-/}" "${RIO_TRUST[@]}" read "$p" 2>&1); then return 0; else rc=$?; fi
  [ "$rc" != 10 ] || { OUT=; return 1; }
  rio_fail "$1" "$rc"
}
# hr <tool> args...: OUT = the host command's answer (host-read: rc 0 read, its documented absent code ABSENT, else UNREADABLE)
hr() {
  local rc t=$1; shift
  if OUT=$("$ROOT_IO" "${RIO_BASE[@]}" --root "$R" "${RIO_TRUST[@]}" host-read -- "$BIN/$t" "$@" 2>&1); then return 0; else rc=$?; fi
  [ "$rc" != 10 ] || { OUT=; return 1; }
  rio_fail "$t $*" "$rc"
}
# um_owner <scope>: the account whose user manager a scope names: user = aether (v1), temper-user = temper (the v2 agent)
um_owner() { if [ "$1" = temper-user ]; then echo "$TEMPER"; else echo "$AETHER"; fi; }
# hrs <scope> systemctl-args: a systemctl read in the system manager or in a user manager (--machine form: [unverified: not run on a real host]);
# the user manager may need a moment to come up, so it is asked up to 5 times; 1 when it never answers (the caller decides)
hrs() {
  local scope=$1 i=0 rc; shift
  if [ "$scope" = system ]; then hr systemctl "$@"; return; fi
  while :; do
    if OUT=$("$ROOT_IO" "${RIO_BASE[@]}" --root "$R" "${RIO_TRUST[@]}" host-read -- "$BIN/systemctl" --user --machine="$(um_owner "$scope")@.host" "$@" 2>&1); then return 0; else rc=$?; fi
    [ "$rc" = 11 ] || rio_fail "systemctl --user $*" "$rc"
    i=$((i + 1)); [ $i -lt 5 ] || return 1
    sleep "$WAIT"
  done
}
# sc <system|user|temper-user> systemctl-args: an ACT on a unit; the user scope goes to aether's user manager, which writes the enable link;
# temper-user goes to uid temper's own manager (the v2 agent)
sc() {
  local scope=$1 i=0; shift
  if [ "$scope" = system ]; then systemctl "$@"; return; fi
  until systemctl --user --machine="$(um_owner "$scope")@.host" "$@"; do
    i=$((i + 1)); [ $i -lt 5 ] || return 1; sleep "$WAIT"
  done
}

parse_args() {
  while [ $# -gt 0 ]; do
    case $1 in
      --live) [ $# -ge 2 ] || refuse "--live needs the tip sha"; TIP=$2; LIVE=1; shift 2;;
      --census) CENSUS=1; shift;;
      *) refuse "unknown argument: $1 (usage: [--census] [--live <tip>]; DRY by default)";;
    esac
  done
  [ $LIVE = 0 ] || [[ $TIP =~ ^[0-9a-f]{7,40}$ ]] || refuse "the tip must be a hex git sha, got '$TIP'"
}

need_root() {
  [ $LIVE = 0 ] && return 0
  hr id -u
  [ "$OUT" = 0 ] || refuse "--live acts as root; run it as the owner's root command"
}

# make_dir <mode> <path> / put_file <mode> <path> (text on stdin): the only writes, by root-io (atomic, mode exact, the chain trusted)
make_dir() { "$ROOT_IO" "${RIO_BASE[@]}" --root "$R" "${RIO_TRUST[@]}" mkdir --mode "$1" -p "$2"; }
put_file() { "$ROOT_IO" "${RIO_BASE[@]}" --root "$R" "${RIO_TRUST[@]}" write --mode "$1" "$2"; }

# act <id> cmd...: the one place an act happens. The id is the mutation handle of the tests.
act() {
  local id=$1 rc; shift
  if [ $LIVE = 0 ]; then echo "DRY $id: $*"; return 0; fi
  echo "act $id: $*"
  if "$@"; then return 0; else rc=$?; fi
  red "act $id failed (rc $rc): $*"
}

# load_account: AHOME, AUID and WHO (every name this uid answers to, for "runs as aether": User= may be a name or a number)
load_account() {
  rd /etc/passwd || refuse "no /etc/passwd under $R"
  grep -q "^$AETHER:" <<< "$OUT" || refuse "no account $AETHER in /etc/passwd"
  AHOME=$(awk -F: -v u=$AETHER '$1==u{print $6}' <<< "$OUT")
  AUID=$(awk -F: -v u=$AETHER '$1==u{print $3}' <<< "$OUT")
  WHO=" $AETHER $AUID $(awk -F: -v i="$AUID" '$3==i{print $1}' <<< "$OUT" | tr '\n' ' ')"
}

# universe <scope>: UN = every unit name of the manager. 1 when the user manager is unreachable (the system manager REFUSES).
universe() {
  local scope=$1 f l
  hrs "$scope" list-unit-files --no-legend --no-pager --type=service,timer,socket,path || return 1
  f=$OUT
  hrs "$scope" list-units --all --no-legend --no-pager --plain --type=service,timer,socket,path || return 1
  l=$(sed 's/^[^A-Za-z0-9_@.\\:-]* *//' <<< "$OUT")
  # a template name (getty@.service) is a file, not a unit: `systemctl show` cannot answer for it, its instances (getty@tty1.service) are listed too
  UN=$({ awk 'NF{print $1}' <<< "$f"; awk 'NF{print $1}' <<< "$l"; } | awk '$1 !~ /@\.[a-z]+$/' | sort -u)
}

# props <scope> unit...: PROPS = one line per unit AS ASKED (an alias keeps the name asked for): name|UnitFileState|ActiveState|User|Triggers|exec|wd
# (exec = the path of ExecStart). A manager that does not answer REFUSES (RED after the first act), unless PROPS_SOFT=1: then props returns 1.
props() {
  local scope=$1; shift
  PROPS=
  [ $# -gt 0 ] || return 0
  hrs "$scope" show --no-pager -p Id -p User -p Triggers -p UnitFileState -p ActiveState -p ExecStart -p WorkingDirectory "$@" || { [ "${PROPS_SOFT:-0}" = 1 ] && return 1; bail "systemctl ($scope) does not answer"; }
  WANTED=$(printf '%s\n' "$@")
  PROPS=$(awk -v want="$WANTED" "$PROPS_AWK" <<< "$OUT")
}

# members <scope> unit...: MEM = name|UnitFileState|ActiveState|M with M=1 when the unit runs as aether (S2). System scope: the resolved
# User= (name or uid, drop-ins included: `systemctl show` merges them), and a timer/socket/path through the service it triggers.
# User scope: every unit of aether's own manager runs as aether, whatever its text says.
members() {
  local scope=$1; shift
  MEM=
  [ $# -gt 0 ] || return 0
  props "$scope" "$@"
  if [ "$scope" = user ]; then MEM=$(awk -F'|' '{print $1"|"$2"|"$3"|1"}' <<< "$PROPS"); return 0; fi
  MEM=$(awk -F'|' -v who="$WHO" "$MEMBERS_AWK" <<< "$PROPS")
}

# triggered <scope> unit...: TRIG_SYS or TRIG_USER = the services the timers among the units start (a timer's Triggers=),
# less the units themselves (they are stopped as listed). Reads the PROPS of the last `members`/`props` call, which must have asked for the timers.
triggered() {
  local scope=$1 t names list=(); shift
  names=$(printf '%s\n' "$@")
  while read -r t; do
    [ -z "$t" ] || grep -Fqx -- "$t" <<< "$names" || list+=("$t")
  done < <(awk -F'|' -v m="$names" "$TRIG_AWK" <<< "$PROPS" | sort -u)
  if [ "$scope" = system ]; then TRIG_SYS=(${list[@]+"${list[@]}"}); else TRIG_USER=(${list[@]+"${list[@]}"}); fi
}
# trig_active: TRIG_ACT = one "<scope> <name>" line per triggered service that is active now (empty when none)
trig_active() {
  local scope set_ n as
  TRIG_ACT=
  for scope in user system; do
    if [ $scope = user ]; then set_=(${TRIG_USER[@]+"${TRIG_USER[@]}"}); else set_=(${TRIG_SYS[@]+"${TRIG_SYS[@]}"}); fi
    [ ${#set_[@]} -gt 0 ] || continue
    props $scope "${set_[@]}"
    while IFS='|' read -r n _ as _; do
      ! is_active "$as" || TRIG_ACT="$TRIG_ACT${TRIG_ACT:+$NL}$scope $n"
    done <<< "$PROPS"
  done
}

is_enabled() { case $1 in enabled|enabled-runtime) return 0;; esac; return 1; }
is_active() { case $1 in active|activating|reloading) return 0;; esac; return 1; }
is_on() { is_enabled "$1" || is_active "$2"; }

# containers: CT_ALL = the names docker knows (`ps -a`), so a missing container is ABSENT by a list, never by the rc of an inspect
containers() { hr docker ps -a --format '{{.Names}}' || bail "docker does not answer"; CT_ALL=$OUT; }
# cstate <name>: CST = "<status> <restart-policy>", the policy carrying its retry count ("on-failure:5"); 1 when there is no such container
cstate() {
  local st pol cnt
  CST=
  grep -Fqx -- "$1" <<< "$CT_ALL" || return 1
  hr docker inspect --type container -f '{{.State.Status}}|{{.HostConfig.RestartPolicy.Name}}|{{.HostConfig.RestartPolicy.MaximumRetryCount}}' "$1" || return 1
  IFS='|' read -r st pol cnt <<< "$OUT"
  pol=${pol:-no}
  case $pol in no) ;; *) case ${cnt:-0} in 0) ;; *) pol=$pol:$cnt;; esac;; esac
  CST="${st:-unknown} $pol"
}
# a container that is up in any way (a restarting or paused one is still v1 running)
ct_up() { case $1 in running|restarting|paused) return 0;; esac; return 1; }

# add_state <line>: appends a line to STATE
add_state() { STATE="$STATE${STATE:+$NL}$1"; }
# read_state: the canonical text of everything step 2 acts on, for the units and containers in SYS_SET, USER_SET and CT_SET (STATE)
read_state() {
  local c
  STATE=
  containers
  if [ ${#SYS_SET[@]} -gt 0 ]; then props system "${SYS_SET[@]}"; add_state "$(awk -F'|' '{print "unit system "$1" "$2" "$3}' <<< "$PROPS")"; fi
  if [ ${#USER_SET[@]} -gt 0 ]; then props user "${USER_SET[@]}"; add_state "$(awk -F'|' '{print "unit user "$1" "$2" "$3}' <<< "$PROPS")"; fi
  for c in ${CT_SET[@]+"${CT_SET[@]}"}; do
    if cstate "$c"; then add_state "container $c $CST"; else add_state "container $c absent -"; fi
  done
}

# v1_dirs: V1_DIRS = the directories v1's units run from (WorkingDirectory and the directory of ExecStart), the ones under ~aether only (a unit that
# runs /usr/bin/java says nothing about v1). [guess: v1's own processes sit under ~aether; the rehearsal host settles it]
v1_dirs() {
  local all=
  if [ ${#SYS_SET[@]} -gt 0 ]; then props system "${SYS_SET[@]}"; all=$PROPS; fi
  if [ ${#USER_SET[@]} -gt 0 ]; then props user "${USER_SET[@]}"; all="$all${all:+$NL}$PROPS"; fi
  V1_DIRS=$(awk -F'|' -v h="$AHOME" "$DIRS_AWK" <<< "$all" | sort -u)
}
# v1_procs: PROCS = one line per process whose command line has a word at or under one of V1_DIRS (the final check: no process runs from v1's
# directories; it says nothing about the owner's other processes)
v1_procs() {
  hr ps -eww -o pid=,args= || bail "ps does not answer"
  PROCS=$(awk -v dirs="$V1_DIRS" "$PROCS_AWK" <<< "$OUT")
}

# state_norm: a restarting container counts as running (docker flips between the two)
state_norm() { printf '%s\n' "$1" | awk '$1=="container"&&$3=="restarting"{$3="running"} {print}'; }

# load_set <state text>: SYS_SET, USER_SET, CT_SET from a record
load_set() {
  SYS_SET=() USER_SET=() CT_SET=()
  local k a b rest
  while read -r k a b rest; do
    case $k in
      unit) if [ "$a" = system ]; then SYS_SET+=("$b"); else USER_SET+=("$b"); fi;;
      container) CT_SET+=("$a");;
    esac
  done <<< "$1"
}

# has_record: REC_TEXT = the record's text; 0 when a record is in place (a line that is not a comment), 1 when there is none or it was rolled back
has_record() {
  rd "$REC" || return 1
  REC_TEXT=$OUT
  grep -qv '^#' <<< "$REC_TEXT"
}

mac_line() {
  local dir
  rdc "$HERE/v1-cli-path" || refuse "no $HERE/v1-cli-path"
  dir=$(grep -v '^[[:space:]]*#' <<< "$OUT" | head -1 | sed 's/[[:space:]]*#.*//')
  if grep -v '^[[:space:]]*#' <<< "$OUT" | grep -q '# unverified'; then
    echo "Mac: export PATH=\"$dir:\$PATH\"   # the v1 CLI directory is UNVERIFIED: confirm it before using this line"
  else echo "Mac: export PATH=\"$dir:\$PATH\""; fi
}
