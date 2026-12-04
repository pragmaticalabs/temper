#!/usr/bin/env bash
# v1-route-probe.sh: the lockout proof's HOST half (design §13.2.2; r13j, ruling C-L1, round2-inputs.md:118). READ ONLY.
# It runs as `sudo -n` at the end of a session that v1-close-route.sh opened with the owner's own command, and reports
# facts the HOST observes about that session; it decides nothing (the Mac half refuses on any miss).
#
#   session <user>   this session's facts, then `ready`; holds the session open until a line or EOF on stdin
#   relay <user>     the facts, then the relay read: one `sock` line per socket in the fd table of every pid with
#                    <user>'s uid (identity-read.sh --only proc --sockets: the ONE /proc rule, C-L3's scope and pid
#                    namespace included), then `ready`; on each `snap` line on stdin it reads again; EOF ends it
#   facts <user>     the facts alone (v1-identity-close.sh calls it for the close's own session)
#
# The facts (one `fact` line each; an unreadable one prints `unreadable fact <what>`):
#   host=<hostname -s>                    the session landed on the host the route names
#   loginuid=<n> user-uid=<n>             pam_loginuid's value for the session (set at sshd/login, kept by sudo)
#   euid=<n>                              0: the probe runs as root
#   ancestors=<n> owned=<n> sudo-n=yes|no every ancestor up to pid 1: how many carry <user>'s uid (real, effective,
#                                         saved or fs), and whether the nearest `sudo` ran with -n (no password)
#   conn pid=<p> age=<s> peer=<a:p>       the nearest sshd ancestor: its age by the host's clock (a reused master
#                                         connection is older than the route's launch) and its peer (information:
#                                         behind a NAT the Mac and bigboy share one address, so a peer never decides)
#   pidns=<inode>                         the probe's pid namespace (4026531836 is the init one)
set -uo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
READER=${V1_READER:-$HERE/identity-read.sh}

hexip() { # <hex addr:port> of /proc/net/tcp: IPv4 dotted (a v4-mapped IPv6 one too), other IPv6 left in hex
  local a=${1%:*} p=${1#*:}
  case $a in 0000000000000000FFFF0000????????) a=${a:24:8} ;; esac
  if [ ${#a} = 8 ]; then printf '%d.%d.%d.%d:%d' 0x${a:6:2} 0x${a:4:2} 0x${a:2:2} 0x${a:0:2} 0x$p; else printf '%s:%d' "$a" 0x$p; fi
}

facts() { # <user>
  local U=$1 au l p n=0 owned=0 sn=no sudo_seen= sshd= u c x st start age ino peer w
  au=$(id -u "$U" 2>/dev/null) || { echo "unreadable fact user $U"; return 0; }
  echo "fact host=$(hostname -s)"
  l=$(cat /proc/self/loginuid 2>/dev/null) || { echo "unreadable fact loginuid"; l=; }
  echo "fact loginuid=${l:-unreadable} user-uid=$au"
  echo "fact euid=$(id -u)"
  p=$PPID
  while [ -n "$p" ] && [ "$p" -gt 1 ]; do
    u=$(awk '/^Uid:/{print $2, $3, $4, $5}' "/proc/$p/status" 2>/dev/null)
    [ -n "$u" ] || { echo "unreadable fact ancestor $p"; break; }
    c=$(cat "/proc/$p/comm" 2>/dev/null); n=$((n+1))
    for x in $u; do [ "$x" = "$au" ] && { owned=$((owned+1)); echo "fact owned-ancestor pid=$p comm=$c"; break; }; done
    if [ "$c" = sudo ] && [ -z "$sudo_seen" ]; then
      sudo_seen=1
      for w in $(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | cut -d' ' -f2-); do
        case $w in --non-interactive|-n|-[!-]*n*) sn=yes; break ;; -*) ;; *) break ;; esac
      done
    fi
    case $c in sshd|sshd-session) [ -z "$sshd" ] && sshd=$p ;; esac
    p=$(sed 's/.*) //' "/proc/$p/stat" 2>/dev/null | awk '{print $2}')
  done
  echo "fact ancestors=$n owned=$owned sudo-n=$sn"
  if [ -n "$sshd" ]; then
    start=$(sed 's/.*) //' "/proc/$sshd/stat" | awk '{print $20}')
    age=$(awk -v s="$start" -v hz="$(getconf CLK_TCK)" '{printf "%d", $1 - s / hz}' /proc/uptime)
    peer=-
    for x in /proc/$sshd/fd/*; do
      ino=$(readlink "$x" 2>/dev/null) || continue
      case $ino in socket:\[*) ino=${ino#socket:[}; ino=${ino%]} ;; *) continue ;; esac
      w=$(awk -v i="$ino" '$10==i && $4=="01" {print $3; exit}' "/proc/$sshd/net/tcp" "/proc/$sshd/net/tcp6" 2>/dev/null)
      [ -n "$w" ] && { peer=$(hexip "$w"); break; }
    done
    echo "fact conn pid=$sshd age=$age peer=$peer"
  else echo "fact conn none"; fi
  echo "fact pidns=$(readlink /proc/self/ns/pid 2>/dev/null | tr -dc 0-9)"
}

case ${1:-} in
  facts) facts "${2:?user}" ;;
  session) facts "${2:?user}"; echo ready; read -r _ || true; echo bye ;;
  relay)
    facts "${2:?user}"
    while :; do
      bash "$READER" "$2" --only proc --sockets 2>&1 | grep -E '^(sock|scope|unreadable) '
      echo ready
      read -r line || break
      [ "$line" = snap ] || break
    done; echo bye ;;
  *) echo "usage: v1-route-probe.sh session|relay|facts <user>" >&2; exit 2 ;;
esac
