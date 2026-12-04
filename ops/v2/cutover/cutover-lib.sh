#!/usr/bin/env bash
# Shared by v1-stop and temper-rollback (sourced, never run). Bash + coreutils + awk only.
#
# Every host fact is read through the tools a root shell has (systemctl, docker, crontab, passwd -S, loginctl's linger
# file, /etc/passwd, /etc/group); CUTOVER_ROOT prefixes the file paths so a test can run against a fake root with fake
# tools first on PATH. Acts go through `act <id> cmd...`: DRY prints, live runs and turns a failure into RED.
# Exit codes: 0 done, 1 REFUSE (nothing was changed), 2 RED (state was or may have been changed; the rollback line is printed).
LC_ALL=C; export LC_ALL
AETHER=aether
R=${CUTOVER_ROOT:-}
REC_DIR=$R/var/lib/temper-cutover
REC=$REC_DIR/v1-record
WAIT=${CUTOVER_WAIT:-1}
LIVE=0 CENSUS=0 TIP=
SYS_SET=() USER_SET=() CT_SET=()
ROLLBACK_LINE=

refuse() { echo "REFUSE: $*" >&2; exit 1; }
red() { echo "RED: $*" >&2; [ -z "$ROLLBACK_LINE" ] || echo "restore with: $ROLLBACK_LINE" >&2; exit 2; }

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

need_root() { [ $LIVE = 0 ] || [ "$(id -u)" = 0 ] || refuse "--live acts as root; run it as the owner's root command"; }

# act <id> cmd...: the one place an act happens. The id is the mutation handle of the tests.
act() {
  local id=$1; shift
  if [ $LIVE = 0 ]; then echo "DRY $id: $*"; return 0; fi
  echo "act $id: $*"
  "$@" || red "act $id failed: $*"
}

# sc <system|user> systemctl-args: the user scope goes to aether's user manager (--machine form: [unverified: not run on a real host]).
sc() {
  local scope=$1 i=0; shift
  if [ "$scope" = system ]; then systemctl "$@"; return; fi
  until systemctl --user --machine="$AETHER@.host" "$@"; do
    i=$((i + 1)); [ $i -lt 5 ] || return 1; sleep "$WAIT"
  done
}

load_account() {
  grep -q "^$AETHER:" "$R/etc/passwd" || refuse "no account $AETHER in $R/etc/passwd"
  AHOME=$(awk -F: -v u=$AETHER '$1==u{print $6}' "$R/etc/passwd")
  AGID=$(awk -F: -v u=$AETHER '$1==u{print $4}' "$R/etc/passwd")
  local primary; primary=$(awk -F: -v g="$AGID" '$3==g{print $1}' "$R/etc/group")
  case $primary in temper|docker) refuse "$AETHER's primary group is $primary; a primary group cannot be dropped (usermod -g first)";; esac
  return 0
}

# universe <scope>: UN = every unit name, UC = the candidates (enabled, or active). Fails when the manager is unreachable.
universe() {
  local scope=$1 f l
  f=$(sc "$scope" list-unit-files --no-legend --no-pager --type=service,timer,socket,path 2>/dev/null) || return 1
  l=$(sc "$scope" list-units --all --no-legend --no-pager --plain --type=service,timer,socket,path 2>/dev/null) || return 1
  l=$(printf '%s\n' "$l" | sed 's/^[^A-Za-z0-9_@.\\:-]* *//')
  UN=$({ printf '%s\n' "$f" | awk 'NF{print $1}'; printf '%s\n' "$l" | awk 'NF{print $1}'; } | sort -u)
  UC=$({ printf '%s\n' "$f" | awk '$2=="enabled"||$2=="enabled-runtime"{print $1}'
         printf '%s\n' "$l" | awk '$3=="active"||$3=="activating"||$3=="reloading"{print $1}'; } | sort -u)
}

# props <scope> unit...: name|UnitFileState|ActiveState|1 when User=, ExecStart or WorkingDirectory names aether or its home
props() {
  local scope=$1; shift
  [ $# -gt 0 ] || return 0
  sc "$scope" show --no-pager -p Id -p User -p ExecStart -p WorkingDirectory -p UnitFileState -p ActiveState "$@" 2>/dev/null |
    awk -v home="$AHOME" 'BEGIN{RS="";FS="\n"}
      { id="";ufs="";as="";txt=""
        for(i=1;i<=NF;i++){ p=index($i,"="); k=substr($i,1,p-1); v=substr($i,p+1)
          if(k=="Id")id=v; else if(k=="UnitFileState")ufs=v; else if(k=="ActiveState")as=v; else txt=txt" "k"="v }
        att=(txt ~ /(^|[^A-Za-z0-9_-])aether([^A-Za-z0-9_-]|$)/) || (home!="" && index(txt,home)>0)
        print id"|"ufs"|"as"|"(att?"1":"0") }'
}

is_enabled() { case $1 in enabled|enabled-runtime) return 0;; esac; return 1; }
is_active() { case $1 in active|activating|reloading) return 0;; esac; return 1; }
is_on() { is_enabled "$1" || is_active "$2"; }

# cstate <name>: "<status> <restart-policy>", fails when there is no such container
cstate() {
  local s; s=$(docker inspect --type container -f '{{.State.Status}} {{.HostConfig.RestartPolicy.Name}}' "$1" 2>/dev/null) || return 1
  set -- $s; echo "$1 ${2:-no}"
}

# read_state: the canonical text of everything step 2 acts on, for the units/containers in SYS_SET/USER_SET/CT_SET.
read_state() {
  local c s out
  [ ${#SYS_SET[@]} -eq 0 ] || props system "${SYS_SET[@]}" | awk -F'|' '{print "unit system "$1" "$2" "$3}'
  [ ${#USER_SET[@]} -eq 0 ] || props user "${USER_SET[@]}" | awk -F'|' '{print "unit user "$1" "$2" "$3}'
  for c in ${CT_SET[@]+"${CT_SET[@]}"}; do s=$(cstate "$c") || s="absent -"; echo "container $c $s"; done
  echo "shell $(awk -F: -v u=$AETHER '$1==u{print $7}' "$R/etc/passwd")"
  echo "lock $(passwd -S "$AETHER" | awk '{print $2}')"
  echo "linger $([ -e "$R/var/lib/systemd/linger/$AETHER" ] && echo yes || echo no)"
  awk -F: -v u=$AETHER '{n=split($4,m,","); for(i=1;i<=n;i++) if(m[i]==u){print "group "$1" "$4; break}}' "$R/etc/group"
  if out=$(crontab -u "$AETHER" -l 2>/dev/null); then
    echo cron-present
    [ -z "$out" ] || printf '%s\n' "$out" | sed 's/^/cron /'
  else echo cron-absent; fi
}

# load_set <file-of-"kind name" lines>: SYS_SET, USER_SET, CT_SET from a state text (record or list)
load_set() {
  SYS_SET=() USER_SET=() CT_SET=()
  local k a b rest
  while read -r k a b rest; do
    case $k in
      unit) if [ "$a" = system ]; then SYS_SET+=("$b"); else USER_SET+=("$b"); fi;;
      container) CT_SET+=("$a");;
    esac
  done < "$1"
}

mac_line() {
  local dir=; dir=$(grep -v '^[[:space:]]*#' "$HERE/v1-cli-path" | head -1 | sed 's/[[:space:]]*#.*//')
  if grep -v '^[[:space:]]*#' "$HERE/v1-cli-path" | grep -q '# unverified'; then
    echo "Mac: export PATH=\"$dir:\$PATH\"   # the v1 CLI directory is UNVERIFIED: confirm it before using this line"
  else echo "Mac: export PATH=\"$dir:\$PATH\""; fi
}
