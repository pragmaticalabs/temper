#!/usr/bin/env bash
# v1-identity-close.sh: the identity close, its host half (design §13.2.2; r13g, restated by r13i and r13j), with its
# reopen and its self-test. Its Mac half is rows/v1-close-route.sh, which opens the owner's routes and runs this over one.
#
# JOURNAL INVARIANT (review-tv2-r13h F6, adopted; check-tv2-r13f G4 kept): before each act the journal holds the full
# content its inverse writes back (a value, or a copy whose md5 is in the act's line), fsynced, with the save's rc
# checked; then the act; then `done <n>`. The reopen inverts every journaled act, last first, done or not, and refuses
# an inverse whose saved copy does not match its md5. `state_of` holds every fact any act changes, and the self-test
# seeds its probe so that every act changes state.
#
# LOCKOUT (C-L1, round2-inputs.md:118): the PROOF is v1-close-route.sh's: it opens a fresh session over every fleet
# route with the owner's own command, the host reports each session's facts (v1-route-probe.sh), and every fleet host's
# relay read sees no new socket of a <user> process while those sessions are held. This script only GUARDS its own
# session with the same host facts (v1-route-probe.sh facts): a loginuid that is readable, set and not <user>'s, and no
# ancestor with <user>'s uid. A guard, not a proof: root can write loginuid, and this script run by hand outside
# v1-close-route.sh skips the relay read (P20's beaten-by). With --hold it prints its facts and `ready` after every
# start check, and acts only on a `go` line from the Mac half; any other line or EOF refuses with nothing done.
#
# PRECONDITION BINDING (F4): --precondition is close-precondition.py's output for THIS host: no `open:` line; its last
# line `precondition <h> green` with h = `hostname -s` = the journal directory's name; its `input starters-sha256=` equal
# to the digest of the `starter` lines identity-read.sh prints now; its `at=` at most $V1_PRECOND_MAX_AGE s old (1800).
#
# REFUSED AT THE START (rc 3, before any act and before the journal exists), read by identity-read.sh (the reader, the
# same authorities): `unit user`, `unit user-loaded`, `cron user`, `setid`, `sudoer runas`, any `unreadable` line, an `at`
# job; and an existing journal.
#
# Acts, in order:
#   a1 shell    usermod -s nologin          pre: the passwd shell
#   a2 lock     usermod -L                  pre: passwd -S status
#   a3 expire   usermod -e 1                pre: the shadow expire field   (PAM account: sshd, cron, atd, su, login;
#                                                                           NOT `sudo -u`, which checks the invoking user: F3)
#   a4 keys     one act per key file the reader lists (sshd's AuthorizedKeysFile): copied into the journal, fsynced,
#               md5 checked, then removed        pre: present:<i>:<md5>:<path>
#   a5 linger   loginctl disable-linger (no logind: the file removed)   pre: present|absent
#   a6 crontab  `crontab -l` saved (rc checked, fsynced), then -r       pre: present:<md5>|absent
#   then the stop (not an act of this script; after a6, before mark, always: the owner's `pkill -KILL -U` before the
#   host's temper first act, row `aether-terminate` after it; F13), then
#   a7 marker   `mark`: refuses while the /proc read is unscoped or a uid-<user> process is left
#
# Usage (Linux, as root; `--precondition -` reads the file from stdin up to a line `.end`):
#   v1-identity-close.sh close <user> /var/lib/temper-v1-close/<h> --precondition <file|-> [--hold] [--apply]
#   v1-identity-close.sh mark  <user> <journal dir> [--hold] [--apply]
#   v1-identity-close.sh reopen <journal dir> [--apply]
#   v1-identity-close.sh arms  [<probe user>]   self-test in a throwaway container (refuses aether, temper, root, any
#                                               existing user)
# Exit: 0 done; 2 usage; 3 a precondition or a refusal; 4 refused target; 1 an arm or an inverse failed.
set -uo pipefail
NOLOGIN=/usr/sbin/nologin
MARKER=${V1_MARKER:-/etc/temper/v1-closed}
SPOOL=/var/spool/cron/crontabs
LINGER=/var/lib/systemd/linger
MAXAGE=${V1_PRECOND_MAX_AGE:-1800}
HERE=$(cd "$(dirname "$0")" && pwd)
READER=${V1_READER:-$HERE/identity-read.sh}
PROBE=${V1_PROBE:-$HERE/v1-route-probe.sh}
INIT_PIDNS=4026531836
APPLY=0; PRECOND=; HOLD=

die() { echo "v1-identity-close: $2" >&2; exit "$1"; }
fsync() { sync "$@" 2>/dev/null || sync; }
jw() { printf '%s\n' "$*" >> "$J/journal"; fsync "$J/journal"; }
run() { if [ "$APPLY" = 1 ]; then "$@"; else echo "dry: $*"; fi; }
home_of() { getent passwd "$1" | cut -d: -f6; }
md5of() { md5sum < "$1" | cut -c1-32; }
logind() { [ -d /run/systemd/system ] && command -v loginctl >/dev/null; }   # sd_booted: a running manager
linger_off() { if logind; then loginctl disable-linger "$1"; else rm -f "$LINGER/$1"; fi; [ ! -e "$LINGER/$1" ]; }
linger_on() { if logind; then loginctl enable-linger "$1"; else install -d "$LINGER" && : > "$LINGER/$1"; fi; [ -e "$LINGER/$1" ]; }

session_ok() { # <user>: a guard (C-L1's host facts for this session); prints the facts
  local U=$1 F l au o
  F=$(bash "$PROBE" facts "$U" 2>&1); printf '%s\n' "$F"
  ! printf '%s\n' "$F" | grep -q '^unreadable ' || die 3 "refused: a fact of this session is unreadable: $(printf '%s\n' "$F" | grep '^unreadable ' | head -1)"
  l=$(printf '%s\n' "$F" | sed -n 's/^fact loginuid=\([^ ]*\) .*/\1/p'); au=$(id -u "$U")
  case $l in ''|*[!0-9]*|4294967295) die 3 "refused: loginuid '$l' is unset or unreadable (no login session)" ;; esac
  [ "$l" != "$au" ] || die 3 "refused: this session's login is $U's (the stop would end it, and it is v1's path)"
  o=$(printf '%s\n' "$F" | sed -n 's/^fact ancestors=[0-9]* owned=\([0-9]*\) .*/\1/p')
  [ "$o" = 0 ] || die 3 "refused: an ancestor of this session runs with $U's uid (owned=${o:-unread})"
}

hold() { # with --hold: the start checks passed; act only on the Mac half's `go`
  [ -n "$HOLD" ] || return 0
  echo ready; local g=; read -r g || true
  [ "$g" = go ] || die 3 "refused: the route proof did not say go (got '${g:-EOF}'): nothing done"
}

precondition() { # <host> <reader output>
  local h=$1 R=$2 inp sha at now
  { [ -n "$PRECOND" ] && [ -r "$PRECOND" ]; } || die 3 "refused: no precondition for $h (--precondition <close-precondition.py's output>)"
  if grep -q '^open: ' "$PRECOND"; then grep '^open: ' "$PRECOND" | sed 's/^/v1-identity-close: /' >&2; die 3 "refused: $h stays open"; fi
  [ "$(tail -n 1 "$PRECOND")" = "precondition $h green" ] || die 3 "refused: the precondition does not end 'precondition $h green'"
  inp=$(grep '^input ' "$PRECOND" | tail -n 1); sha=$(echo "$inp" | sed -n 's/.*starters-sha256=\([0-9a-f]*\).*/\1/p'); at=$(echo "$inp" | sed -n 's/.* at=\([0-9]*\).*/\1/p')
  { [ -n "$sha" ] && [ -n "$at" ]; } || die 3 "refused: the precondition has no input line (not close-precondition.py's output)"
  now=$(date +%s); [ $((now - at)) -le "$MAXAGE" ] || die 3 "refused: the precondition is $((now - at)) s old (max $MAXAGE)"
  [ "$(printf '%s\n' "$R" | grep '^starter ' | LC_ALL=C sort -u | sha256sum | cut -c1-64)" = "$sha" ] || die 3 "refused: the starters changed since the precondition was read"
}

close_user() { # <user> <journal dir>
  local U=$1 n=0 h hn pre R bad f i k m
  J=$2; getent passwd "$U" >/dev/null || die 4 "no user $U"
  [ "$(id -u)" = 0 ] || die 2 "needs root"
  hn=$(hostname -s); [ "$(basename "$J")" = "$hn" ] || die 3 "refused: the journal directory names $(basename "$J"), this host is $hn"
  [ -e "$J/journal" ] && die 3 "journal $J/journal exists: reopen it first"
  session_ok "$U"
  R=$(bash "$READER" "$U") || die 3 "refused: the reader failed"
  bad=$(printf '%s\n' "$R" | grep -E '^(unit user|unit user-loaded|cron user|setid|sudoer runas|unreadable) ')
  [ -z "$bad" ] || { printf '%s\n' "$bad" | sed 's/^/v1-identity-close: starts outside the close: /' >&2; die 3 "refused: a starter the close cannot disarm"; }
  [ "$(printf '%s\n' "$R" | awk '$1=="at"{print $2}')" = 0 ] || die 3 "refused: $U has at jobs"
  precondition "$hn" "$R"
  hold
  h=$(home_of "$U")
  [ "$APPLY" = 1 ] && { install -d -m 0700 "$J"; : > "$J/journal"; chmod 0600 "$J/journal"; fsync "$J"; jw "close $U $(date -u +%FT%TZ)"; }
  act() { # <kind> <pre> <command...>
    local kind=$1 pre=$2; shift 2; n=$((n+1))
    [ "$APPLY" = 1 ] && jw "act $n $kind $U pre=$pre"
    run "$@" || { echo "act $n $kind failed" >&2; return 1; }
    [ "$APPLY" = 1 ] && jw "done $n"
    [ -n "${KILL_AFTER:-}" ] && [ "$n" = "$KILL_AFTER" ] && { echo "killed after act $n"; exit 9; }
    return 0
  }
  act shell "$(getent passwd "$U" | cut -d: -f7)" usermod -s "$NOLOGIN" "$U" || return 1
  act lock "$(passwd -S "$U" | awk '{print $2}')" usermod -L "$U" || return 1
  pre=$(getent shadow "$U" | cut -d: -f8); act expire "${pre:--}" usermod -e 1 "$U" || return 1
  i=0
  while read -r f; do
    [ -n "$f" ] || continue; i=$((i+1))
    if [ "$APPLY" = 1 ]; then cp -a "$f" "$J/keys.$i" || die 1 "save of $f failed"; fsync "$J/keys.$i"; fsync "$J"; m=$(md5of "$J/keys.$i"); [ "$m" = "$(md5of "$f")" ] || die 1 "save of $f differs"; else m=dry; fi
    act keys "present:$i:$m:$f" rm -f "$f" || return 1
  done < <(printf '%s\n' "$R" | sed -n 's/^keys present //p')
  [ "$i" = 0 ] && { act keys absent true || return 1; }
  if [ -e "$LINGER/$U" ]; then act linger present linger_off "$U" || return 1; else act linger absent true || return 1; fi
  if [ -e "$SPOOL/$U" ]; then
    command -v crontab >/dev/null || die 3 "a crontab spool exists and crontab is missing"
    if [ "$APPLY" = 1 ]; then crontab -u "$U" -l > "$J/crontab.new" || die 1 "the crontab save failed (rc $?)"; fsync "$J/crontab.new"; mv "$J/crontab.new" "$J/crontab"; fsync "$J"; m=$(md5of "$J/crontab"); else m=dry; fi
    act crontab "present:$m" crontab -u "$U" -r || return 1
  else act crontab absent true || return 1; fi
  [ "$APPLY" = 1 ] && jw "acts-done"
  return 0
}

mark() { # <user> <journal dir>: the marker, last, only when the /proc read is scoped and no uid-U process is left
  local U=$1 n c sc r x self one ns PR; J=$2; [ -r "$J/journal" ] || die 3 "no journal in $J"
  n=$(awk '$1=="act"{k=$2} END{print k+0}' "$J/journal")
  [ -z "$HOLD" ] || session_ok "$U"
  PR=$(bash "$READER" "$U" --only proc 2>&1)   # the reader's /proc rule, the one count (C-L3)
  c=$(printf '%s\n' "$PR" | grep -c '^proc '); sc=$(printf '%s\n' "$PR" | grep '^scope proc ')
  r=$(echo "$sc" | sed -n 's/.* read=\([0-9]*\).*/\1/p'); x=$(echo "$sc" | sed -n 's/.* unreadable=\([0-9]*\).*/\1/p')
  self=$(echo "$sc" | sed -n 's/.* self=\([a-z]*\).*/\1/p'); one=$(echo "$sc" | sed -n 's/.* pid1=\([a-z]*\).*/\1/p'); ns=$(echo "$sc" | sed -n 's/.* pidns=\([0-9]*\).*/\1/p')
  { [ "${r:-0}" -ge 1 ] && [ "$x" = 0 ] && [ "$self" = yes ] && [ "$one" = yes ] && [ "$ns" = "$INIT_PIDNS" ]; } || die 3 "refused: /proc read=$r unreadable=$x self=$self pid1=$one pidns=$ns (an unscoped count is not 0)"
  [ "$c" = 0 ] || die 3 "$c processes with uid $U remain: the stop first (row aether-terminate, or Table V's act)"
  hold
  n=$((n+1)); [ "$APPLY" = 1 ] && jw "act $n marker $U pre=$([ -e "$MARKER" ] && echo present || echo absent):dir$([ -d "$(dirname "$MARKER")" ] && echo present || echo absent)"
  run sh -c "install -d -m 0755 '$(dirname "$MARKER")' && printf '%s %s\n' '$(hostname)' '$(date -u +%FT%TZ)' > '$MARKER' && chmod 0644 '$MARKER'" || return 1
  [ "$APPLY" = 1 ] && { jw "done $n"; jw "closed"; }
  [ -n "${KILL_AFTER:-}" ] && [ "$n" = "$KILL_AFTER" ] && { echo "killed after act $n"; exit 9; }
  return 0
}

reopen() { # <journal dir>: invert every journaled act, last first, from its recorded pre-state
  J=$1; [ -r "$J/journal" ] || die 3 "no journal in $J"
  local U line kind pre i m p fail=0
  U=$(awk '$1=="close"{print $2; exit}' "$J/journal")
  while read -r line; do
    kind=$(echo "$line" | awk '{print $3}'); pre=${line#*pre=}
    case $kind in
      marker) case $pre in absent*) run rm -f "$MARKER" ;; esac
              case $pre in *:dirabsent) run rmdir "$(dirname "$MARKER")" ;; esac ;;
      crontab) case $pre in present:*) m=${pre#present:}
                 if [ "$(md5of "$J/crontab" 2>/dev/null)" = "$m" ]; then run crontab -u "$U" "$J/crontab"; else echo "reopen: the saved crontab does not match $m: not installed" >&2; fail=1; fi ;; esac ;;
      linger) [ "$pre" = present ] && { run linger_on "$U" || fail=1; } ;;
      keys) case $pre in present:*) p=${pre#present:}; i=${p%%:*}; p=${p#*:}; m=${p%%:*}; p=${p#*:}
              if [ "$(md5of "$J/keys.$i" 2>/dev/null)" = "$m" ]; then run cp -a "$J/keys.$i" "$p"; else echo "reopen: the saved key file $i does not match $m: not restored" >&2; fail=1; fi ;; esac ;;
      expire) if [ "$pre" = - ]; then run chage -E -1 "$U"; else run chage -E "$pre" "$U"; fi ;;
      lock) [ "$pre" = P ] && run usermod -U "$U" ;;
      shell) run usermod -s "$pre" "$U" ;;
    esac
  done < <(tac "$J/journal" | awk '$1=="act"')
  [ "$APPLY" = 1 ] && { printf 'reopened %s\n' "$(date -u +%FT%TZ)" >> "$J/journal"; fsync "$J/journal"; }
  return $fail
}

state_of() { # <user>: every fact any act changes, one line, for the inverse comparison
  local U=$1 h f k=""; h=$(home_of "$U")
  for f in .ssh/authorized_keys .ssh/authorized_keys2; do k="$k,$([ -e "$h/$f" ] && md5of "$h/$f" | cut -c1-8 || echo absent)"; done
  printf '%s|%s|%s|keys=%s|linger=%s|cron=%s|marker=%s\n' "$(getent passwd "$U")" "$(getent shadow "$U" | cut -d: -f2 | cut -c1)$(getent shadow "$U" | cut -d: -f3-)" \
    "$(passwd -S "$U" | awk '{print $2}')" "$k" "$([ -e "$LINGER/$U" ] && echo present || echo absent)" \
    "$([ -e "$SPOOL/$U" ] && crontab -u "$U" -l 2>/dev/null | md5sum | cut -c1-8 || echo absent)" "$([ -e "$MARKER" ] && echo present || echo absent)/dir=$([ -d "$(dirname "$MARKER")" ] && echo present || echo absent)"
}

arms() { # self-test on a throwaway user; prints one line per arm: ok|BAD
  local P=${1:-v1close-probe} bad=0 base got k JD out N O H T
  case $P in aether|temper|root) die 4 "refused: $P";; esac
  getent passwd "$P" >/dev/null && die 4 "refused: $P exists"
  [ "$(id -u)" = 0 ] || die 2 "needs root"
  for t in crontab sudo systemd-analyze sha256sum; do command -v $t >/dev/null || die 2 "arms needs $t (the box installs cron, sudo, systemd)"; done
  APPLY=1; MARKER=$(mktemp -d)/etc-temper/v1-closed; H=$(hostname -s); T=$(mktemp -d)
  useradd -m -s /bin/bash "$P" && echo "$P:probe-$$-pw" | chpasswd
  O=${P}o; useradd -m -s /bin/bash -G sudo "$O" && echo "$O:owner-$$-pw" | chpasswd     # the owner's route user
  cp -a /etc/sudoers "$T/sudoers.orig"   # C-L2's owner cost: root's and the admin groups' (ALL) runas narrowed to root
  sed -i -E '/^(root|%sudo|%admin)[[:space:]]/ s/=\(ALL(:ALL)?\)/=(root:ALL)/' /etc/sudoers
  seed() { # every act changes state (F6): two key files, a linger file, a crontab
    install -d -m 0700 -o "$P" "$(home_of "$P")/.ssh"
    echo "ssh-ed25519 AAAAprobe probe" > "$(home_of "$P")/.ssh/authorized_keys"; echo "ssh-ed25519 AAAAprobe2 probe2" > "$(home_of "$P")/.ssh/authorized_keys2"
    install -d "$LINGER"; : > "$LINGER/$P"; echo '* * * * * /bin/true' | crontab -u "$P" -
  }
  printf '%s | probe-keys | key:plain | none | retired:a4 | census retired by=owner\n%s | probe-cron | cron:true | none | retired:a6 | census retired by=owner\n' "$H" "$H" > "$T/rows"
  printf 'consumer %s probe-keys retired a4 by=owner\nconsumer %s probe-cron retired a6 by=owner\n' "$H" "$H" > "$T/census"
  mkpre() { bash "$READER" "$P" > "$T/read" 2>&1; python3 -I "$HERE/close-precondition.py" "$T/rows" "$H" --user "$P" --host-read "$T/read" --census "$T/census" \
            --tickets /dev/null --registry /dev/null --mac-read /dev/null > "$T/pre" 2>&1; PRECOND=$T/pre; }
  asowner() { ( echo "$(id -u "$O")" > /proc/self/loginuid; "$@" ); }
  closemark() { asowner close_user "$P" "$1" && mark "$P" "$1"; }
  chk() { if [ "$2" = "$3" ]; then echo "ok   $1: $4"; else echo "BAD  $1: wanted $2, got $3: $4"; bad=1; fi; }
  seed; mkpre
  chk A00-precondition-green "precondition $H green" "$(tail -n 1 "$T/pre")" "close-precondition.py's own output for the probe (F4: never a hand-typed file)"
  out=$(su "$P" -c 'id -un' 2>&1); chk A0-open-control-su "$P" "$out" "su as root before the close"
  base=$(state_of "$P")
  JD=$T/c1/$H; closemark "$JD" >/dev/null || { echo "BAD close failed: $(asowner close_user "$P" "$T/cx/$H" 2>&1 | tail -2)"; bad=1; }
  N=$(awk '$1=="act"{k=$2} END{print k+0}' "$JD/journal")
  out=$(su "$P" -c 'id -un' 2>&1); chk A1-su-refused "refused" "$([ "$out" = "$P" ] && echo ran || echo refused)" "su $P -c: $(echo "$out" | head -1)"
  out=$(su -s /bin/sh "$P" -c 'id -un' 2>&1); chk A2-expiry-alone-refused "refused" "$([ "$out" = "$P" ] && echo ran || echo refused)" "su -s /bin/sh (nologin bypassed, expiry alone): $(echo "$out" | head -1)"
  out=$(runuser -u "$P" -- id -un 2>&1); chk A3-runuser-root-residual "$P" "$out" "runuser -u as root still runs (risk 15, named, not claimed)"
  out=$(sudo -n -u "$P" -- id -un 2>&1); chk A3b-sudo-u-refused "refused" "$([ "$out" = "$P" ] && echo ran || echo refused)" "sudo -u $P as root, root's runas narrowed to (root) (C-L2's owner cost; sudo checks the INVOKING user, so the expiry alone never refused it: F3): $(echo "$out" | head -1 | cut -c1-80)"
  chk A4-keys-aside "absent,absent" "$(for f in authorized_keys authorized_keys2; do [ -e "$(home_of "$P")/.ssh/$f" ] && echo -n present, || echo -n absent,; done | sed 's/,$//')" "both key files sshd reads"
  chk A5-shell nologin "$(getent passwd "$P" | cut -d: -f7 | sed 's#.*/##')" "the passwd shell"
  chk A5b-linger-off absent "$([ -e "$LINGER/$P" ] && echo present || echo absent)" "the linger file"
  chk A5c-crontab-off absent "$([ -e "$SPOOL/$P" ] && echo present || echo absent)" "the crontab spool"
  chk A6-marker-last "marker" "$(awk '$1=="act"{k=$3} END{print k}' "$JD/journal")" "the last act ($N acts)"
  reopen "$JD" >/dev/null; got=$(state_of "$P")
  chk A7-reopen-inverse "$base" "$got" "state (passwd, shadow, both key files, linger, crontab, marker) after close+reopen equals before"
  out=$(su "$P" -c 'id -un' 2>&1); chk A8-open-after-reopen "$P" "$out" "su after the reopen"
  for k in $(seq 1 "$N"); do
    JD=$T/k$k/$H; ( KILL_AFTER=$k closemark "$JD" >/dev/null )
    chk "A9-killed-at-$k-changed" "differs" "$([ "$(state_of "$P")" = "$base" ] && echo equal || echo differs)" "the partial close changed the state (the arm reaches act $k)"
    reopen "$JD" >/dev/null
    chk "A9-kill-after-act-$k" "$base" "$(state_of "$P")" "killed after act $k, then reopened from the journal"
  done
  # mutations: a reopen that skips one inverse must be red, for each kind the round trip holds (the instrument can fail)
  for kind in expire linger crontab keys; do
    JD=$T/m-$kind/$H; closemark "$JD" >/dev/null; sed -i "s/ $kind / $kind-skipped /" "$JD/journal"; reopen "$JD" >/dev/null
    chk "A10-mutant-skip-$kind-is-red" "differs" "$([ "$(state_of "$P")" = "$base" ] && echo equal || echo differs)" "a reopen without the $kind inverse"
    chage -E -1 "$P"; seed
  done
  JD=$T/m-save/$H; closemark "$JD" >/dev/null; echo '# corrupted' >> "$JD/crontab"; reopen "$JD" >/dev/null 2>"$T/err"; r=$?
  chk A10e-corrupt-save-refused "1:absent" "$r:$([ -e "$SPOOL/$P" ] && echo present || echo absent)" "a saved crontab whose md5 differs is not installed: $(head -1 "$T/err")"
  chage -E -1 "$P"; seed; mkpre; base=$(state_of "$P")
  refuse() { # <arm> <what> [command]: a close that must refuse rc 3 and change nothing
    local JR rc st b0; b0=$(state_of "$P"); JR=$T/r-$1/$H; out=$( ( ${3:-asowner} close_user "$P" "$JR" ) 2>&1 >/dev/null ); rc=$?; st=$(state_of "$P")
    chk "$1" "rc3-unchanged-nojournal" "rc$rc-$([ "$st" = "$b0" ] && echo unchanged || echo changed)-$([ -e "$JR/journal" ] && echo journal || echo nojournal)" "$2"
    echo "     refusal: $(echo "$out" | tr '\n' ' ' | cut -c1-220)"
  }
  OK=$PRECOND
  PRECOND=$T/p.open; { grep -v '^precondition ' "$OK"; echo "open: consumer lane-mutate not migrated (no INGESTED PASSED mutate on cloudbb-10)"; echo "precondition $H open 1"; } > "$PRECOND"; refuse A11-open-consumer-refused "a precondition with an open consumer"
  PRECOND=$T/p.other; sed "s/^precondition $H green\$/precondition cloudbb-9 green/" "$OK" > "$PRECOND"; refuse A12-other-host-refused "a green precondition of another host (F4)"
  PRECOND=; refuse A13-no-precondition-refused "no --precondition"
  PRECOND=$T/p.hand; printf 'precondition %s green\n' "$H" > "$PRECOND"; refuse A13b-hand-typed-refused "a hand-typed two-line file (F4)"
  PRECOND=$T/p.old; sed -E "s/ at=[0-9]+/ at=$(( $(date +%s) - MAXAGE - 60 ))/" "$OK" > "$PRECOND"; refuse A14-stale-refused "a precondition older than $MAXAGE s (F4)"
  PRECOND=$OK; echo '*/5 * * * * /usr/bin/plant' | crontab -u "$P" -; refuse A15-starters-changed-refused "a starter added after the checker read (F4)"; echo '* * * * * /bin/true' | crontab -u "$P" -
  out=$( (asowner close_user "$P" "$T/r-A16/cloudbb-9") 2>&1 >/dev/null ); chk A16-journal-names-another-host 3 "$?" "the journal directory names another host (F4): $(echo "$out" | tail -1)"
  plain() { ( "$@" ); }
  refuse A17-loginuid-unset-refused "loginuid unset (no login session)" plain
  asprobe() { ( echo "$(id -u "$P")" > /proc/self/loginuid; "$@" ); }
  refuse A18-login-is-the-closing-user "a session that descends from a $P login" asprobe
  # A19: an ancestor with P's uid (C-L1's third fact): the close runs under a P-owned shell that reached root by sudo
  printf '%s ALL=(root) NOPASSWD: ALL\n' "$P" > /etc/sudoers.d/v1anc; chmod 0440 /etc/sudoers.d/v1anc
  printf '#!/bin/bash\nexport V1_READER=%q V1_PROBE=%q\nsource %q/v1-identity-close.sh --source-only\nAPPLY=1; PRECOND=%q; MARKER=%q; close_user %q %q\n' "$READER" "$PROBE" "$HERE" "$OK" "$MARKER" "$P" "$T/r-A19/$H" > "$T/anc.sh"; chmod 0755 "$T/anc.sh"
  ancestor() { ( echo "$(id -u "$O")" > /proc/self/loginuid; runuser -u "$P" -- sudo -n bash "$T/anc.sh" ); }
  refuse A19-ancestor-with-the-users-uid "a root close whose ancestor runs with $P's uid (sudo from a $P shell)" ancestor
  rm -f /etc/sudoers.d/v1anc
  holdno() { ( echo "$(id -u "$O")" > /proc/self/loginuid; HOLD=1; "$@" < <(echo abort) ); }
  refuse A20-hold-without-go "--hold and the Mac half says abort, not go" holdno
  useradd -M -s /bin/bash v1planter; echo "v1planter ALL=($P) NOPASSWD: ALL" > /etc/sudoers.d/v1plant; chmod 0440 /etc/sudoers.d/v1plant
  refuse A21-sudo-runas-grant-refused "a sudoers runas grant of $P (F3)"
  echo "v1planter ALL=(ALL) NOPASSWD: /usr/bin/id" > /etc/sudoers.d/v1plant
  refuse A21b-all-runas-narrow-command-refused "an (ALL) runas with one command reaches $P (C-L2, never waived)"; rm -f /etc/sudoers.d/v1plant; userdel v1planter
  install -d /usr/local/lib/systemd/system; printf '[Service]\nUser = %s\nExecStart=/bin/true\n' "$P" > /usr/local/lib/systemd/system/v1plant.service
  refuse A22-unit-user-spaced-refused "User = $P (spaces) in /usr/local/lib/systemd/system (F8)"; rm -f /usr/local/lib/systemd/system/v1plant.service
  printf '* * * * * %s /bin/true\n' "$P" > /etc/cron.d/v1plant; refuse A23-cron-d-user-column-refused "an /etc/cron.d line with the user column $P (F8)"; rm -f /etc/cron.d/v1plant
  cp /bin/true "$(home_of "$P")/t"; chown "$P" "$(home_of "$P")/t"; chmod 4755 "$(home_of "$P")/t"; refuse A24-setid-refused "a setuid file the user owns (the header's claim, now code; F8)"; rm -f "$(home_of "$P")/t"
  PRECOND=$OK; JD=$T/green/$H; (asowner close_user "$P" "$JD" >/dev/null 2>&1); chk A25-green-control-closes 0 "$?" "the same close, green precondition, the owner's session"
  reopen "$JD" >/dev/null
  chage -E -1 "$P"; crontab -u "$P" -r 2>/dev/null; userdel -r "$P" 2>/dev/null; userdel -r "$O" 2>/dev/null; rm -f "$LINGER/$P"
  cp -a "$T/sudoers.orig" /etc/sudoers
  echo "arms: bad=$bad"; return $bad
}

[ "${1:-}" = --source-only ] && return 0 2>/dev/null
cmd=${1:-}; shift || true
prev=; for a in "$@"; do [ "$a" = --apply ] && APPLY=1; [ "$a" = --hold ] && HOLD=1; [ "$prev" = --precondition ] && PRECOND=$a; prev=$a; done
case $cmd in
  close) [ $# -ge 2 ] || die 2 "usage: close <user> <journal dir> --precondition <file|-> [--hold] [--apply]"
         if [ "$PRECOND" = - ]; then PRECOND=$(mktemp)   # v1-close-route.sh sends it on stdin, ended by `.end`
           while IFS= read -r line && [ "$line" != .end ]; do printf '%s\n' "$line"; done > "$PRECOND"; fi
         close_user "$1" "$2" ;;
  mark) [ $# -ge 2 ] || die 2 "usage: mark <user> <journal dir> [--hold] [--apply]"; mark "$1" "$2" ;;
  reopen) [ $# -ge 1 ] || die 2 "usage: reopen <journal dir> [--apply]"; reopen "$1" ;;
  arms) arms "${1:-}" ;;
  *) die 2 "usage: close|mark|reopen|arms" ;;
esac
