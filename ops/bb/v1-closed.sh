#!/usr/bin/env bash
# v1-closed.sh drain|closed: the reader of design §13.2.3 (temper v2 S0A). READ ONLY: it writes nothing and tries nothing; a closed fact is
# read, never probed. It runs as root and exits 4 otherwise (P16: never as `aether`, which after the close cannot run it).
#
#   drain   (before the close)  lock, drain.queue, drain.units, then the census
#   closed  (after the close)   marker, identity, then the census
#
# Each gate line is `<key> <closed form>` or `<key> <other value> <path>`; a read that cannot be made prints `unreadable <path>`.
# v1_closed(h) is true iff the non-census lines are EXACTLY `lock closed`, `drain.queue empty`, `drain.units empty` (drain) and
# `marker closed`, `identity closed` (closed). Any other line, `unreadable` included, a missing or a second line for a key, is false.
# The census (`census (process|unit|container) <identity> <shown>` and `census-unreadable <pid>`) lists presence and is never a verdict.
#
# The helpers `identity-read.sh` and `identity-check.py` (the design's rows, byte for byte) sit beside this file. The reader takes no path
# option: the account is `aether`, the marker is /etc/temper/v1-closed, the queue is ~aether/work/queue, the units ~aether/.temper/jobs.
# Optional input: /etc/temper/standing, lines `container <name> kept <reason>`, the census's `kept` dispositions for identity-check.py
# (absent = none kept: every live container is then red).
#
# Window (L-3): the verdict is of a SNAPSHOT over a WINDOW, not of an instant. The gate reads, the identity listings and the census run one
# after another (the /proc census last); a process that writes and exits between two of them can be missed by both. The reader neither locks
# nor bounds the window; a caller that needs more than a snapshot reads again.
# Existence (M-1): every path test is three-way, read / proven absent (ENOENT) / `unreadable`; a failed stat of any other kind is never "absent".
# That holds for the census's /proc walk, /proc/sys/kernel/random/boot_id and /run/user/<uid> (and the systemctl that reads it) as well.
set -u
export PATH=/usr/sbin:/usr/bin:/sbin:/bin LC_ALL=C
[ "$(id -u)" = 0 ] || { echo "v1-closed: needs root (uid 0)" >&2; exit 4; }
mode=${1:-}
case $mode in drain|closed) ;; *) echo "usage: v1-closed.sh drain|closed" >&2; exit 2 ;; esac
HERE=$(cd "$(dirname "$0")" && pwd)
U=aether
MARKER=/etc/temper/v1-closed
STANDING=/etc/temper/standing

# every printed byte below 0x20 or 0x7f is one space (the put_refused rule): a name with a newline cannot start a second line
put() { printf '%s' "$*" | tr '\000-\037\177' ' '; echo; }
unread() { put "unreadable $1"; }

uid=$(id -u "$U" 2>/dev/null) || { unread "passwd $U"; exit 3; }
H=$(getent passwd "$U" | cut -d: -f6)
[ -n "$H" ] || { unread "passwd $U"; exit 3; }
Q=$H/work/queue

# st3 <path>: sets ST to the file type (the path is there, links followed), ABSENT (ENOENT only) or UNREAD (any other failure)
st3() {
  local o
  if o=$(stat -L -c '%F' -- "$1" 2>&1); then ST=$o
  else case $o in *"No such file or directory"*) ST=ABSENT ;; *) ST=UNREAD ;; esac
  fi
}

# entries of one directory, NUL-separated into SOH so a name may hold any byte; rc != 0 is a walk error, never a shorter listing
entries() { # <dir>: sets ENT (array); returns 1 when the walk failed
  local out; ENT=()
  out=$(set -o pipefail; find "$1" -mindepth 1 -maxdepth 1 -print0 2>/dev/null | tr '\0' '\1') || return 1
  [ -z "$out" ] || IFS=$'\1' read -r -d '' -a ENT < <(printf '%s' "${out%$'\1'}")
  return 0
}

if [ "$mode" = drain ]; then
  # lock: what makes closed_v2_close return 0 (bb-queue-lib.sh): the marker and its mode record exist, waiting/ and running/ exist, no write bit
  bad=0
  for f in CLOSED-V2 CLOSED-V2.modes; do
    st3 "$Q/$f"
    case $ST in ABSENT) put "lock absent $Q/$f"; bad=1 ;; UNREAD) unread "$Q/$f"; bad=1 ;; esac
  done
  for d in waiting running; do
    st3 "$Q/$d"
    if [ "$ST" = UNREAD ]; then unread "$Q/$d"; bad=1; continue; fi
    if [ "$ST" != directory ]; then put "lock absent $Q/$d"; bad=1; continue; fi
    w=$(find "$Q/$d" -maxdepth 0 -perm /222 2>&1) || { unread "$Q/$d"; bad=1; continue; }
    [ -z "$w" ] || { put "lock writable $Q/$d"; bad=1; }
  done
  [ "$bad" = 1 ] || echo "lock closed"

  # drain.queue: waiting/ and running/ hold no entry
  bad=0
  for d in waiting running; do
    if [ ! -d "$Q/$d" ]; then unread "$Q/$d"; bad=1; continue; fi
    entries "$Q/$d" || { unread "$Q/$d"; bad=1; continue; }
    for e in "${ENT[@]+"${ENT[@]}"}"; do put "drain.queue entry $e"; bad=1; done
  done
  [ "$bad" = 1 ] || echo "drain.queue empty"

  # drain.units: every unit directory with a `marker` also has an `rc` (JobGc.java:41-45; UnitFile.java:14, :24)
  bad=0; J=$H/.temper/jobs
  if [ ! -d "$J" ]; then unread "$J"; bad=1
  elif ! entries "$J"; then unread "$J"; bad=1
  else
    for e in "${ENT[@]+"${ENT[@]}"}"; do
      st3 "$e"
      if [ "$ST" = UNREAD ]; then unread "$e"; bad=1; continue; fi
      [ "$ST" = directory ] || continue
      st3 "$e/marker"
      if [ "$ST" = UNREAD ]; then unread "$e/marker"; bad=1; continue; fi
      [ "$ST" != ABSENT ] || continue
      st3 "$e/rc"
      case $ST in ABSENT) put "drain.units open $e"; bad=1 ;; UNREAD) unread "$e/rc"; bad=1 ;; esac
    done
  fi
  [ "$bad" = 1 ] || echo "drain.units empty"
else
  # marker: owner, group and mode by lstat (a link is its own type, never followed); /etc/temper by lstat
  node() { # <path> <type> <mode> <label>: prints the first deviation; returns 1 when there is one
    local st t o g m
    if ! st=$(stat -c '%F|%U|%G|%a' -- "$1" 2>&1); then
      case $st in *"No such file"*) put "marker absent $1" ;; *) unread "$1" ;; esac; return 1
    fi
    IFS='|' read -r t o g m <<< "$st"
    case $t in "$2"|"regular empty file") ;; *) put "marker $4type=${t// /_} $1"; return 1 ;; esac
    [ "$o" = root ] || { put "marker $4owner=$o $1"; return 1; }
    [ "$g" = root ] || { put "marker $4group=$g $1"; return 1; }
    [ "$m" = "$3" ] || { put "marker $4mode=$m $1"; return 1; }
  }
  if node "$(dirname "$MARKER")" directory 755 dir- && node "$MARKER" "regular file" 644 ""; then echo "marker closed"; fi

  # identity: identity-read.sh's whole listings through identity-check.py's predicate; exactly its five `closed` lines, else its RED lines
  standing=
  st3 "$STANDING"
  case $ST in
    ABSENT) ;;
    UNREAD) unread "$STANDING" ;;
    *) standing=$(cat "$STANDING" 2>/dev/null) || { unread "$STANDING"; standing=; } ;;
  esac
  if [ ! -r "$HERE/identity-read.sh" ]; then unread "$HERE/identity-read.sh"
  elif [ ! -r "$HERE/identity-check.py" ]; then unread "$HERE/identity-check.py"
  else
    res=$(set -o pipefail; bash "$HERE/identity-read.sh" "$U" 2>/dev/null | python3 -I "$HERE/identity-check.py" "$uid" <(printf '%s\n' "$standing") 2>&1); rc=$?
    want=$'closed account\nclosed spools\nclosed units\nclosed processes\nclosed containers'
    if [ "$rc" = 0 ] && [ "$res" = "$want" ]; then echo "identity closed"
    elif printf '%s\n' "$res" | grep -q '^RED '; then printf '%s\n' "$res" | grep '^RED ' | while IFS= read -r l; do put "identity $l"; done
    else unread "identity-read rc=$rc"
    fi
  fi
fi

# gone <pid>: a pid whose directory is proven absent (ENOENT, it exited) is not listed; any other stat of it is `census-unreadable`
gone() { st3 "/proc/$1"; [ "$ST" = ABSENT ] || echo "census-unreadable $1"; }

# census: presence, never a verdict. The reader's own ancestry chain (a pid walk at the read) is not listed.
chain=" $$ "; p=$$
while [ "${p:-0}" -gt 1 ] 2>/dev/null; do
  p=$(awk '/^PPid:/{print $2}' "/proc/$p/status" 2>/dev/null); [ -n "$p" ] || break
  chain="$chain$p "
done
boot=$(tr -d '\n' < /proc/sys/kernel/random/boot_id 2>/dev/null)
[ -n "$boot" ] || unread /proc/sys/kernel/random/boot_id
seen=0; one=no
for s in /proc/[0-9]*/status; do
  pid=${s#/proc/}; pid=${pid%/status}
  st3 "$s"
  if [ "$ST" = ABSENT ]; then continue; elif [ "$ST" = UNREAD ]; then echo "census-unreadable $pid"; continue; fi
  l=$(awk '/^Uid:/{print $2, $3, $4, $5}' "$s" 2>/dev/null)
  if [ -z "$l" ]; then gone "$pid"; continue; fi
  seen=$((seen+1)); [ "$pid" = 1 ] && one=yes
  mine=no; for x in $l; do [ "$x" = "$uid" ] && mine=yes; done
  [ "$mine" = yes ] || continue
  case $chain in *" $pid "*) continue ;; esac
  ticks=$(sed -E 's/^.*\) //' "/proc/$pid/stat" 2>/dev/null | awk '{print $20}')
  if ! de=$(stat -L -c '%d:%i' "/proc/$pid/exe" 2>/dev/null) || [ -z "$ticks" ]; then
    gone "$pid"; continue
  fi
  argv=$(tr '\000' ' ' < "/proc/$pid/cmdline" 2>/dev/null | sed 's/ *$//')
  [ -n "$argv" ] || argv="[$(cat "/proc/$pid/comm" 2>/dev/null)]"
  put "census process $boot/$pid/$ticks/$de $argv"
done
{ [ "$seen" -ge 1 ] && [ "$one" = yes ]; } || unread /proc

st3 "/run/user/$uid"
case $ST in
  ABSENT) ;;
  directory)
    if ! command -v systemctl >/dev/null; then unread "systemctl /run/user/$uid"
    elif lu=$(systemctl --user --machine="$U@.host" list-units --all --plain --no-legend 2>&1); then
      printf '%s\n' "$lu" | awk 'NF{print $1}' | while IFS= read -r unit; do
        fp=$(systemctl --user --machine="$U@.host" show -p FragmentPath --value "$unit" 2>/dev/null)
        put "census unit ${unit// /_} ${fp:--}"
      done
    else unread "user units of $U"
    fi ;;
  *) unread "/run/user/$uid" ;;
esac

# docker: the socket decides that a daemon is here (M-2); the CLI is only the way to read it. A socket and no CLI on the pinned PATH is a read
# that cannot be made, never "no daemon".
st3 /var/run/docker.sock
case $ST in
  ABSENT) ;;
  socket)
    if ! command -v docker >/dev/null; then unread "docker-cli /var/run/docker.sock"
    elif cs=$(docker -H unix:///var/run/docker.sock ps -a --no-trunc --format '{{.ID}} {{.Image}} {{.Labels}}' 2>&1); then
      printf '%s\n' "$cs" | while IFS= read -r l; do [ -z "$l" ] || put "census container $l"; done
    else unread "docker ps"
    fi ;;
  *) unread /var/run/docker.sock ;;
esac
exit 0
