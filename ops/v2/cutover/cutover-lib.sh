#!/usr/bin/env bash
# Shared by v1-stop and temper-rollback (sourced, never run). Bash + coreutils + awk only.
#
# Every host fact is read through the tools a root shell has (systemctl, docker, crontab, passwd -S, loginctl's linger
# file, /etc/passwd, /etc/group); CUTOVER_ROOT prefixes the file paths so a test can run against a fake root with fake
# tools first on PATH. Acts go through `act <id> cmd...`: DRY prints, live runs and turns a failure into RED.
# Exit codes: 0 done, 1 REFUSE (nothing was changed), 2 RED (state was or may have been changed; the rollback line is printed).
# Two invariants live here once. S2 (the census): the v1 set is defined by WHO a thing runs as (members), never by text in it.
# S1 (the lock): lock_violations proves from the host's own state that aether can neither authenticate, nor open a session, nor
# have anything run as it; no act reaches into ~aether or aether's user manager (C-BB6-USERUNITS): the manager is simply down.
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

# act <id> cmd...: the one place an act happens. The id is the mutation handle of the tests. ACT_OK="0 1" names the exit codes
# that are no failure (pkill exits 1 when nothing matched: nothing to kill is not a failed act).
act() {
  local id=$1 rc ok; shift
  if [ $LIVE = 0 ]; then echo "DRY $id: $*"; return 0; fi
  echo "act $id: $*"
  "$@"; rc=$?
  for ok in ${ACT_OK:-0}; do [ "$rc" != "$ok" ] || return 0; done
  red "act $id failed (rc $rc): $*"
}

# sc <system|user> systemctl-args: the user scope goes to aether's user manager (--machine form: [unverified: not run on a real host]).
# Only ever for READS (list/show): C-BB6-USERUNITS, no act is ever sent to aether's user manager.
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
  AUID=$(awk -F: -v u=$AETHER '$1==u{print $3}' "$R/etc/passwd")
  # every name this uid answers to, for "runs as aether" (User= may be a name, a number, or another name of the same uid)
  WHO=" $AETHER $AUID $(awk -F: -v i="$AUID" '$3==i{print $1}' "$R/etc/passwd" | tr '\n' ' ')"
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

# props <scope> unit...: one line per unit AS ASKED (an alias keeps the name asked for): name|UnitFileState|ActiveState|User|Triggers
props() {
  local scope=$1; shift
  [ $# -gt 0 ] || return 0
  sc "$scope" show --no-pager -p Id -p User -p Triggers -p UnitFileState -p ActiveState "$@" 2>/dev/null |
    awk -v want="$(printf '%s\n' "$@")" 'BEGIN{RS="";FS="\n"; split(want,w,"\n")}
      { u="";ufs="";as="";trg=""
        for(i=1;i<=NF;i++){ p=index($i,"="); k=substr($i,1,p-1); v=substr($i,p+1)
          if(k=="User")u=v; else if(k=="UnitFileState")ufs=v; else if(k=="ActiveState")as=v; else if(k=="Triggers")trg=v }
        print w[NR]"|"ufs"|"as"|"u"|"trg }'
}

# members <scope> unit...: name|UnitFileState|ActiveState|M with M=1 when the unit runs as aether (S2). System scope: the resolved
# User= (name or uid, drop-ins included: `systemctl show` merges them), and a timer/socket/path through the service it triggers.
# User scope: every unit of aether's own manager runs as aether, whatever its text says.
members() {
  local scope=$1; shift
  [ $# -gt 0 ] || return 0
  if [ "$scope" = user ]; then props user "$@" | awk -F'|' '{print $1"|"$2"|"$3"|1"}'; return; fi
  props system "$@" | awk -F'|' -v who="$WHO" '
    function runs(u) { return u != "" && index(who, " " u " ") > 0 }
    { n[NR] = $1; ufs[$1] = $2; as[$1] = $3; usr[$1] = $4; trg[$1] = $5 }
    END { for (i = 1; i <= NR; i++) { x = n[i]; m = runs(usr[x])
            if (!m && x ~ /\.(timer|socket|path)$/) { t = trg[x]; if (t == "") { t = x; sub(/\.[a-z]+$/, ".service", t) }
              k = split(t, ts, " "); for (j = 1; j <= k; j++) if (runs(usr[ts[j]])) m = 1 }
            print x "|" ufs[x] "|" as[x] "|" (m ? 1 : 0) } }'
}

is_enabled() { case $1 in enabled|enabled-runtime) return 0;; esac; return 1; }
is_active() { case $1 in active|activating|reloading) return 0;; esac; return 1; }
is_on() { is_enabled "$1" || is_active "$2"; }

# cstate <name>: "<status> <restart-policy>", the policy carrying its retry count ("on-failure:5"); fails when there is no such container
cstate() {
  local s st pol cnt
  s=$(docker inspect --type container -f '{{.State.Status}}|{{.HostConfig.RestartPolicy.Name}}|{{.HostConfig.RestartPolicy.MaximumRetryCount}}' "$1" 2>/dev/null) || return 1
  IFS='|' read -r st pol cnt <<< "$s"
  pol=${pol:-no}
  case $pol in no) ;; *) case ${cnt:-0} in 0) ;; *) pol=$pol:$cnt;; esac;; esac
  echo "${st:-unknown} $pol"
}
# a container that is up in any way (a restarting or paused one is still v1 running)
ct_up() { case $1 in running|restarting|paused) return 0;; esac; return 1; }

# read_state [nouser]: the canonical text of everything step 2 acts on, for the units/containers in SYS_SET/USER_SET/CT_SET. With
# `nouser` the user-manager units are not read (v1-stop's final check: the manager is expected to be down, and is judged as such).
read_state() {
  local c s out
  [ ${#SYS_SET[@]} -eq 0 ] || props system "${SYS_SET[@]}" | awk -F'|' '{print "unit system "$1" "$2" "$3}'
  [ "${1:-}" = nouser ] || [ ${#USER_SET[@]} -eq 0 ] || props user "${USER_SET[@]}" | awk -F'|' '{print "unit user "$1" "$2" "$3}'
  for c in ${CT_SET[@]+"${CT_SET[@]}"}; do s=$(cstate "$c") || s="absent -"; echo "container $c $s"; done
  echo "shell $(awk -F: -v u=$AETHER '$1==u{print $7}' "$R/etc/passwd")"
  echo "lock $(passwd -S "$AETHER" | awk '{print $2}')"
  echo "expire $(awk -F: -v u=$AETHER '$1==u{print ($8==""||$8=="-1")?"never":$8}' "$R/etc/shadow")"
  echo "linger $([ -e "$R/var/lib/systemd/linger/$AETHER" ] && echo yes || echo no)"
  awk -F: -v u=$AETHER '{n=split($4,m,","); for(i=1;i<=n;i++) if(m[i]==u){print "group "$1" "$4; break}}' "$R/etc/group"
  if out=$(crontab -u "$AETHER" -l 2>/dev/null); then
    echo cron-present
    [ -z "$out" ] || printf '%s\n' "$out" | sed 's/^/cron /'
  else echo cron-absent; fi
}

# same_state <a> <b>: the two states are equal as far as the rollback owes: a group list is compared by aether's membership only (never
# the other members: they may change between step 2 and the rollback), and a restarting container counts as running.
state_norm() { printf '%s\n' "$1" | awk '$1=="group"{print $1" "$2; next} $1=="container"&&$3=="restarting"{$3="running"} {print}'; }

# days_to_date <days since epoch>: YYYY-MM-DD (usermod -e takes dates)
days_to_date() { date -u -d "@$(( $1 * 86400 ))" +%F; }

# at_jobs: the queued at jobs of aether (atq lists every user's for root); nothing when this host has no at
at_jobs() {
  command -v atq >/dev/null 2>&1 || return 0
  atq 2>/dev/null | awk -v who="$WHO" 'NF && index(who, " " $NF " ") > 0'
}

# pam_account <service>: the account lines of a PAM service as "module", @include and include/substack followed
pam_account() {
  local f=$R/etc/pam.d/$1 a b c d
  [ "${2:-0}" -lt 6 ] && [ -r "$f" ] || return 0
  while read -r a b c d; do
    case $a in
      @include) pam_account "$b" $(( ${2:-0} + 1 ));;
      account) case $b in include|substack) pam_account "$c" $(( ${2:-0} + 1 ));; *) echo "${c##*/}";; esac;;
    esac
  done < <(sed -e 's/#.*//' -e 's/\[[^]]*\]/BR/' -e 's/^-//' "$f")
}

# lock_violations: S1, one line per door aether can still use after step 2, read from the host's own state ("" when every door is shut):
# sshd and PAM's decision for aether (password, key, any PAM path, a forwarded port needs a login first), at, cron, the user manager
# (linger, a session, user@<uid>.service) and anyone who can act as aether (sudoers, polkit). Honest limits [unverified: no real host]:
# sshd Match blocks beyond `sshd -T -C`, HostbasedAuthentication, GSSAPI, pam_access/pam_succeed_if, at.allow/deny, cron.allow/deny.
lock_violations() {
  local cfg usepam deny allow denied=0 locked=0 expired=0 hash exp first m p w
  hash=$(awk -F: -v u=$AETHER '$1==u{print $2}' "$R/etc/shadow"); exp=$(awk -F: -v u=$AETHER '$1==u{print $8}' "$R/etc/shadow")
  case $hash in '!'*|'*'*) locked=1;; esac
  case $exp in ''|*[!0-9]*) ;; *) [ "$exp" -gt $(( $(date +%s) / 86400 )) ] || expired=1;; esac
  if ! cfg=$(sshd -T -C "user=$AETHER,host=localhost,addr=127.0.0.1" 2>/dev/null); then
    echo "ssh: cannot read what sshd would decide for $AETHER (sshd -T failed)"
  else
    usepam=$(echo "$cfg" | awk '$1=="usepam"{print $2; f=1} END{if(!f)print "yes"}')
    deny=$(echo "$cfg" | awk '$1=="denyusers"{$1=""; print}'); allow=$(echo "$cfg" | awk '$1=="allowusers"{$1=""; print}')
    for p in $deny; do [[ $AETHER == $p || $AUID == $p ]] && denied=1; done
    if [ -n "$allow" ] && [ $denied = 0 ]; then denied=1; for p in $allow; do [[ $AETHER == $p ]] && denied=0; done; fi
    if [ $denied = 1 ]; then :
    elif [ "$usepam" = yes ]; then
      first=$(pam_account sshd | grep -E '^pam_(permit|deny|unix)\.so$' | head -1)
      case $first in
        pam_deny.so) ;;
        pam_unix.so) [ $expired = 1 ] || echo "ssh: UsePAM yes and pam_unix account does not check the lock: $AETHER is not expired, a key still logs in" ;;
        pam_permit.so) echo "ssh: UsePAM yes and the PAM account stack of sshd starts with pam_permit: nothing stops $AETHER (lock and expiry are not read)" ;;
        *) echo "ssh: UsePAM yes and the PAM account stack of sshd has no pam_unix/pam_permit/pam_deny line: cannot tell whether $AETHER can log in" ;;
      esac
    else
      { [ $locked = 1 ] || [ $expired = 1 ]; } || echo "ssh: UsePAM no and $AETHER is neither locked nor expired"
    fi
  fi
  if m=$(at_jobs) && [ -n "$m" ]; then echo "at: a job of $AETHER is queued: $(echo "$m" | head -1)"; fi
  if [ -e "$R/var/lib/systemd/linger/$AETHER" ]; then echo "user manager: linger is still on"; fi
  m=$(loginctl list-sessions --no-legend 2>/dev/null | awk -v who="$WHO" 'NF && (index(who, " " $2 " ") > 0 || index(who, " " $3 " ") > 0)')
  [ -z "$m" ] || echo "session: a login session of $AETHER is open: $(echo "$m" | head -1)"
  m=$(props system "user@$AUID.service" | awk -F'|' '$3=="active"||$3=="activating"||$3=="reloading"{print $1" is "$3}')
  [ -z "$m" ] || echo "user manager: user@$AUID.service is still up ($m): $AETHER's user units can run"
  w=$(cat "$R"/etc/sudoers "$R"/etc/sudoers.d/* 2>/dev/null | awk -v who="$WHO" '
        /^[ \t]*#/ { next }
        { s = $0; while (match(s, /\([^)]*\)/)) { g = substr(s, RSTART + 1, RLENGTH - 2); s = substr(s, RSTART + RLENGTH)
            n = split(g, t, /[ ,:]+/); for (i = 1; i <= n; i++) { u = t[i]; sub(/^#/, "", u); if (u != "" && index(who, " " u " ") > 0) { print; next } } } }' | head -1)
  [ -z "$w" ] || echo "sudo: a sudoers rule lets someone run as $AETHER: $w"
  w=$(cat "$R"/etc/polkit-1/rules.d/*.rules 2>/dev/null | grep -v '^[[:space:]]*//' | grep -E "(\"$AETHER\"|\"$AUID\")" | grep 'Result.YES' | head -1)
  [ -z "$w" ] || echo "polkit: a rule grants $AETHER: $w"
  return 0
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
