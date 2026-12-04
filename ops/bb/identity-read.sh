#!/usr/bin/env bash
# identity-read.sh <user> [--only proc [--sockets]]: the `identity` key's raw lines (design §13.2.3; r13g, restated by
# r13i and r13j). READ ONLY; runs as root (exit 4 otherwise), never as <user>. `--only proc` prints the host line and the
# proc class alone: the ONE /proc count that mark (v1-identity-close.sh) and the route probe (v1-route-probe.sh) use;
# `--sockets` adds `sock <pid> <inode> <comm>` for every socket in the fd table of each counted pid (C-L1's relay read).
#
# INVARIANT (review-tv2-r13h F7/F8, adopted): each starter class and each count is read from the AUTHORITY that executes
# it, and every read prints its SCOPE. A read that cannot be made prints `unreadable <class> <what>`; identity-check.py
# turns any `unreadable` line, a missing scope, a zero scope or a missing control RED. No error is silenced into a
# shorter listing. r13j (check-tv2-r13i N7): EVERY class that is not a single fact prints a scope line, `at` and the
# loaded units and containers included, so identity-check.py derives the required scopes from one table (SCOPED). The local rules this replaces (r13h): three fixed unit directories and `^\s*User=`; `/etc/crontab`
# and `/etc/cron.d` read only for the home; `find / -xdev`; one key file; `/proc` read with `2>/dev/null`.
#
#   class      authority (what executes it)                         lines                         scope
#   account    passwd, shadow (sshd, login, su, cron, atd read them) account shell= pw= expire=    -
#   sudo       sudo itself: `sudo -l -U <u>` for every account,      sudoer runas <u> <user> (via <m>) scope sudo users=<n> | absent
#              uid 0 included (C-L2: a runas list with ALL, <user>, #<uid>, %<a group of user> or %#<gid> reaches
#              <user> and is RED, never waived; sudo -l prints Runas_Alias names expanded; a `!` is not honoured: a
#              list that reaches <user> through one member is red whatever it denies elsewhere, fail closed)
#   keys       sshd: `sshd -T -C user=<user>` AuthorizedKeysFile     keys present <file>           scope keys files=<n> source=sshd|default matches=<m>
#              and AuthorizedKeysCommand (without sshd: its default   keys command <cmd>
#              `.ssh/authorized_keys .ssh/authorized_keys2`); a       unreadable keys conditional <file>:<line>
#              `Match` block of sshd_config(.d) that sets a key file
#              depends on the client, which one -C cannot evaluate
#   linger     logind's file /var/lib/systemd/linger/<user>          linger present|absent         -
#   cron       cron: the user's spool; every system table cron       cron present|absent           scope cron tables=<n>
#              parses with its user column (/etc/crontab,            cron user <file>:<line>
#              /etc/cron.d/*); every root-run table or run-parts      cron home <file>
#              file naming the home (spools, cron.*/, anacrontab)
#   at         atd's queue (atq; its rc is checked)                  at <n>                        scope at queue=atd|absent
#   units      systemd: `systemd-analyze unit-paths` (every path the unit user <file>                 scope units paths=<n> files=<m> manager=yes|no
#              manager reads, drop-ins included, whitespace around   unit home <file>
#              `=` allowed); with a running manager also            unit exec-owned <prog> (<w>)
#              `systemctl show -p User` of every loaded unit         unit user-loaded <unit>       ... loaded=<n> (manager=yes)
#   setid      each mount without `nosuid` (/proc/self/mountinfo)    setid <file>                  scope setid mounts=<n>
#   proc       the kernel: every /proc/<pid>/status Uid: line, read  proc <pid>                    scope proc read=<n> unreadable=<m> self=yes|no pid1=yes|no pidns=<inode>
#              in the INIT pid namespace (C-L3: pid:[4026531836];
#              any other is a namespace that hides pids: RED)
#   container  root's dockerd                                        container <name> user= ...    scope container listed=<n> | daemon=none
#   marker     /etc/temper/v1-closed                                 marker present|absent         -
#   starter    (the precondition's coverage) each key line by its forced program or `plain`, each spool line's program,
#              each user unit enabled in the home
set -uo pipefail
U=${1:?user}; [ "$(id -u)" = 0 ] || { echo "identity-read: needs root" >&2; exit 4; }
ONLY=; SOCK=; [ "${2:-}" = --only ] && ONLY=${3:-}; [ "${4:-}" = --sockets ] && SOCK=1
PROC=${V1_PROC:-/proc}
uid=$(id -u "$U") || exit 3; h=$(getent passwd "$U" | cut -d: -f6)
echo "host $(hostname -s)"   # F4: the read names the host it was taken on

# proc: every pid's four uids, with its scope, two controls and the pid namespace (F7; C-L3)
proc_read() {
  local pr=0 pu=0 self=no one=no s p l x f ino
  for s in "$PROC"/[0-9]*/status; do
    [ -e "$s" ] || continue; p=${s#"$PROC"/}; p=${p%/status}
    l=$(awk '/^Uid:/{print $2, $3, $4, $5}' "$s" 2>/dev/null)
    if [ -z "$l" ]; then [ -d "$PROC/$p" ] && pu=$((pu+1)); continue; fi
    pr=$((pr+1)); [ "$p" = 1 ] && one=yes; [ "$p" = "$$" ] && self=yes
    for x in $l; do
      [ "$x" = "$uid" ] || continue
      echo "proc $p"
      if [ -n "$SOCK" ]; then
        if [ -r "$PROC/$p/fd" ] && ls "$PROC/$p/fd" >/dev/null 2>&1; then
          for f in "$PROC/$p"/fd/*; do ino=$(readlink "$f" 2>/dev/null) || continue
            case $ino in socket:\[*) ino=${ino#socket:[}; echo "sock $p ${ino%]} $(cat "$PROC/$p/comm" 2>/dev/null)" ;; esac; done
        elif [ -d "$PROC/$p" ]; then pu=$((pu+1)); fi
      fi
      break
    done
  done
  echo "scope proc read=$pr unreadable=$pu self=$self pid1=$one pidns=$(readlink "$PROC/self/ns/pid" 2>/dev/null | tr -dc 0-9)"
}
if [ "$ONLY" = proc ]; then proc_read; exit 0; fi
echo "account shell=$(getent passwd "$U" | cut -d: -f7) pw=$(passwd -S "$U" | awk '{print $2}') expire=$(getent shadow "$U" | cut -d: -f8)"

# sudo: the runas grants sudo itself computes
if command -v sudo >/dev/null; then
  n=0; ug=" $(id -nG "$U") "
  while IFS=: read -r name _ _ _; do
    [ "$name" = "$U" ] && continue; n=$((n+1))   # every other account, root included (C-L2)
    out=$(sudo -n -l -U "$name" 2>&1); rc=$?
    if [ $rc -ne 0 ] && ! printf '%s' "$out" | grep -q 'is not allowed to run sudo'; then echo "unreadable sudo $name"; continue; fi
    printf '%s\n' "$out" | sed -n 's/^[[:space:]]*(\([^):]*\)[:)].*/\1/p' | tr ',' '\n' | sed 's/^ *//; s/ *$//' | while read -r r; do
      case $r in
        ALL|"$U"|"#$uid") echo "sudoer runas $name $U (via $r)" ;;           # C-L2: never waived, uid 0 included
        %\#*) case " $(id -G "$U") " in *" ${r#%#} "*) echo "sudoer runas $name $U (via $r)";; esac ;;
        %*) case $ug in *" ${r#%} "*) echo "sudoer runas $name $U (via $r)";; esac ;;
      esac
    done
  done < <(getent passwd)
  echo "scope sudo users=$n"
else echo "scope sudo absent"; fi

# keys: the files sshd reads for this user
akf=; akc=; src=default
if command -v sshd >/dev/null; then
  t=$(sshd -T -C "user=$U,host=localhost,addr=127.0.0.1" 2>&1); rc=$?
  if [ $rc -eq 0 ]; then src=sshd; akf=$(printf '%s\n' "$t" | awk '$1=="authorizedkeysfile"{$1=""; print}'); akc=$(printf '%s\n' "$t" | awk '$1=="authorizedkeyscommand"{print $2}')
  else echo "unreadable keys sshd -T"; fi
fi
[ -n "$akf" ] || akf=".ssh/authorized_keys .ssh/authorized_keys2"
kn=0; keyfiles=()
for f in $akf; do
  f=${f//%h/$h}; f=${f//%u/$U}; f=${f//%U/$uid}; f=${f//%%/%}; case $f in /*) ;; *) f=$h/$f ;; esac
  kn=$((kn+1)); if [ -e "$f" ] || [ -L "$f" ]; then echo "keys present $f"; keyfiles+=("$f"); fi
done
[ -n "$akc" ] && [ "$akc" != none ] && echo "keys command $akc"
# a key file set inside a Match block depends on the client: one -C evaluation cannot see it (N7): unreadable, RED
km=0
for f in /etc/ssh/sshd_config /etc/ssh/sshd_config.d/*.conf; do
  [ -f "$f" ] || continue; [ -r "$f" ] || { echo "unreadable keys $f"; continue; }
  km=$((km+1)); awk -v f="$f" 'tolower($1)=="match"{m=1; next} m && tolower($1) ~ /^authorizedkeys(file|command)$/ {print "unreadable keys conditional " f ":" NR}' "$f"
done
echo "scope keys files=$kn source=$src matches=$km"

echo "linger $([ -e "/var/lib/systemd/linger/$U" ] && echo present || echo absent)"

# cron: every table cron parses
spool=/var/spool/cron/crontabs; ct=0
echo "cron $([ -e "$spool/$U" ] && echo present || echo absent)"
for f in /etc/crontab /etc/cron.d/*; do
  [ -f "$f" ] || continue; ct=$((ct+1)); [ -r "$f" ] || { echo "unreadable cron $f"; continue; }
  awk -v u="$U" -v id="$uid" -v f="$f" '!/^[[:space:]]*(#|$)/ && !/^[[:space:]]*[A-Za-z_]+[[:space:]]*=/ { usr = ($1 ~ /^@/) ? $2 : $6; if (usr == u || usr == id) print "cron user " f ":" NR }' "$f"
done
for f in "$spool"/* /etc/crontab /etc/cron.d/* /etc/anacrontab /etc/cron.hourly/* /etc/cron.daily/* /etc/cron.weekly/* /etc/cron.monthly/*; do
  [ -f "$f" ] || continue; [ "$f" = "$spool/$U" ] && continue
  case $f in /etc/crontab|/etc/cron.d/*) ;; *) ct=$((ct+1)) ;; esac
  if [ -r "$f" ]; then grep -qsF "$h/" "$f" && echo "cron home $f"; else echo "unreadable cron $f"; fi
done
echo "scope cron tables=$ct"
if command -v atq >/dev/null; then
  if aq=$(atq 2>&1); then echo "at $(printf '%s\n' "$aq" | awk -v u="$U" 'NF && $NF==u' | wc -l | tr -d ' ')"; echo "scope at queue=atd"
  else echo "unreadable at atq: $(printf '%s' "$aq" | head -1)"; echo "at -1"; echo "scope at queue=atd"; fi
else echo "at 0"; echo "scope at queue=absent"; fi

# units: every path the manager reads
if command -v systemd-analyze >/dev/null && up=$(systemd-analyze unit-paths 2>/dev/null) && [ -n "$up" ]; then :; else echo "unreadable units systemd-analyze unit-paths"; up=; fi
np=0; nf=0; ufiles=$(mktemp)
for d in $up; do
  [ -d "$d" ] || continue; np=$((np+1))
  find "$d" -maxdepth 2 \( -type f -o -type l \) \( -path '*.d/*.conf' -o ! -path '*.d/*' \) 2>"$ufiles.err" >> "$ufiles" || echo "unreadable units $d"
done
nf=$(sort -u "$ufiles" | grep -c .)
sort -u "$ufiles" | while read -r f; do
  [ -r "$f" ] || { echo "unreadable units $f"; continue; }
  grep -qsE "^[[:space:]]*User[[:space:]]*=[[:space:]]*($U|$uid)[[:space:]]*$" "$f" && echo "unit user $f"
  grep -qsF "$h/" "$f" && echo "unit home $f"
done
for x in $(sort -u "$ufiles" | xargs -r grep -hsE '^[[:space:]]*Exec[A-Za-z]*[[:space:]]*=' | sed -E 's/^[^=]*=[[:space:]]*[-@:+!]*//; s/[[:space:]].*//' | grep '^/' | sort -u); do
  w=$x; while [ "$w" != / ]; do [ -e "$w" ] && [ "$(stat -c %U "$w")" = "$U" ] && { echo "unit exec-owned $x ($w)"; break; }; w=$(dirname "$w"); done
done
rm -f "$ufiles" "$ufiles.err"
mgr=no; ld=
if [ -d /run/systemd/system ] && command -v systemctl >/dev/null; then
  mgr=yes; ld=0
  if lu=$(systemctl list-units --all --plain --no-legend 2>&1); then
    ld=$(printf '%s\n' "$lu" | grep -c .)
    for unit in $(printf '%s\n' "$lu" | awk '{print $1}'); do
      v=$(systemctl show -p User --value "$unit" 2>&1) || { echo "unreadable units show $unit"; continue; }
      [ "$v" = "$U" ] && echo "unit user-loaded $unit"
    done
  else echo "unreadable units systemctl list-units"; fi
fi
echo "scope units paths=$np files=$nf manager=$mgr${ld:+ loaded=$ld}"

# setid: each mount that honours setuid
nm=0
while read -r mp opts fst; do
  case ",$opts," in *,nosuid,*) continue ;; esac
  case $fst in proc|sysfs|cgroup|cgroup2|devpts|mqueue|debugfs|tracefs|securityfs|pstore|bpf|configfs|fusectl|hugetlbfs|autofs|binfmt_misc|nsfs) continue ;; esac
  mp=$(printf '%b' "${mp//\\/\\0}"); nm=$((nm+1))   # mountinfo writes a space as \040; %b reads \0040
  out=$(find "$mp" -xdev -user "$U" -perm /6000 -print 2>&1); rc=$?
  printf '%s\n' "$out" | grep -v '^find: ' | grep . | sed 's/^/setid /'
  [ $rc -eq 0 ] || echo "unreadable setid $mp"
done < <(awk '{ for (i = 7; i <= NF; i++) if ($i == "-") { print $5, $6, $(i + 1); break } }' "$PROC/self/mountinfo" 2>/dev/null)
echo "scope setid mounts=$nm"

proc_read

if command -v docker >/dev/null && [ -S /var/run/docker.sock ]; then
  ids=$(docker -H unix:///var/run/docker.sock ps -aq 2>&1) || { echo "unreadable container docker ps"; ids=; }
  echo "scope container listed=$(printf '%s\n' $ids | grep -c .)"
  for c in $ids; do docker -H unix:///var/run/docker.sock inspect -f 'container {{.Name}} user={{if .Config.User}}{{.Config.User}}{{else}}image{{end}} restart={{.HostConfig.RestartPolicy.Name}} state={{.State.Status}} image={{.Config.Image}}' "$c" 2>&1 || echo "unreadable container $c"; done | sed 's#container /#container #'
else echo "container none-daemon"; echo "scope container daemon=none"; fi
echo "marker $([ -e /etc/temper/v1-closed ] && echo present || echo absent)"

# starters (the precondition's coverage)
for f in "${keyfiles[@]+"${keyfiles[@]}"}"; do
  [ -r "$f" ] || { echo "unreadable keys $f"; continue; }
  sed -E -n '/^[[:space:]]*(#|$)/d; s/.*command="(exec )?([^" ]*).*/starter key \2/p; /command=/!s/.*/starter key plain/p' "$f" | sed -E 's#starter key .*/#starter key #'
done | sort -u
[ -r "$spool/$U" ] && grep -vE '^[[:space:]]*(#|$)|^[A-Za-z_]+=' "$spool/$U" | awk '{ s = ($1 ~ /^@/) ? 2 : 6; p = ""
  for (i = s; i <= NF; i++) { w = $i; if (w ~ /^(\/usr\/bin\/|\/bin\/)?(setsid|nice|ionice|env|nohup)$/ || w ~ /^-/) continue; p = w; break }
  n = split(p, q, "/"); print "starter cron " ((p == "") ? "unparsed-line-" NR : q[n]) }' | sort -u
[ -d "$h/.config/systemd/user" ] && find "$h/.config/systemd/user" -path '*.wants/*' | awk -F/ '{print "starter unit " $NF}' | sort -u
exit 0
