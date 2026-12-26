#!/bin/bash
# mkroot.sh DIR SCRIPT [premirror]: the fake host of the temper-update tests. DIR/root is the fake `/`, DIR/tools the fake tools (a PATH of fakes and links to
# the real git, python3, env), DIR/state the fakes' logs and switches, DIR/remote.git the "GitHub" (main = c1 <- c2; branch side = s1 off c1).
# Nothing here is root: the test user stands in for uid 0 through the seam (seam.json: uid), so "foreign" is a path pattern the seam lists.
set -eu
D=$1; S=$2; mode=${3:-}
umask 022
# no background git in the fixture's repositories: it makes and removes files while the script walks the mirror
export GIT_CONFIG_COUNT=2 GIT_CONFIG_KEY_0=gc.auto GIT_CONFIG_VALUE_0=0 GIT_CONFIG_KEY_1=maintenance.auto GIT_CONFIG_VALUE_1=false
R=$D/root; T=$D/tools; ST=$D/state
rm -rf "$D"; mkdir -p "$R" "$T" "$ST" "$D/work"
for t in git env; do ln -s "$(command -v $t)" "$T/$t"; done
# python3 logs its argv (the install steps must run it as `-IS`), then is the real one
printf '#!/bin/sh\nPATH=/usr/bin:/bin:$PATH\nD=$(cd "$(dirname "$0")/.." && pwd)\necho "python3 $*" >> "$D/state/python.log"\nexec %s "$@"\n' "$(command -v python3)" > "$T/python3"; chmod 755 "$T/python3"
UPD=$R/usr/local/lib/temper-v2
mkdir -p "$UPD/install" "$UPD/provision" "$R/etc/temper" "$R/var/lib" "$R/run" "$R/home/temper/.temper" "$R/srv/temper"
cp "$S" "$UPD/install/temper-update"; chmod 755 "$UPD/install/temper-update"
printf 'root:x:0:0:root:/root:/bin/sh\naether:x:1000:1000::/home/aether:/bin/bash\ntemper:x:1001:1001::%s:/bin/bash\ntemperd:x:1002:1002::/nonexistent:/usr/sbin/nologin\ntpc:x:1003:1003::/nonexistent:/bin/sh\n' "/home/temper" > "$R/etc/passwd"
printf 'host testhost\ndigest %s\nlogin-key /etc/temper/login.pub\nadmin siy\n' "$(printf 'd%.0s' $(seq 64))" > "$R/etc/temper/update.conf"
: > "$R/etc/temper/ledger"
printf 'root\n' > "$R/etc/cron.allow"; printf 'root\n' > "$R/etc/at.allow"
printf 'root /usr/local/lib/temper-tools\nprovisioned mvn java git\nmaven apache-maven-t https://x sha512:0\njava zulu-t https://x sha256:0\n' > "$UPD/provision/toolchain"
TOOLS=$R/usr/local/lib/temper-tools
mkdir -p "$TOOLS/apache-maven-t/bin" "$TOOLS/zulu-t/bin"
echo java > "$TOOLS/zulu-t/bin/java"; chmod 755 "$TOOLS/zulu-t/bin/java"
# ---- fake mvn: logs, then writes the four artifacts the recipe builds (switches in state/: mvn-fail, mvn-sleep = block until killed, mvn-symlink, mvn-hardlink)
cat > "$TOOLS/apache-maven-t/bin/mvn" <<'EOF'
#!/bin/sh
ST=$(cd "$(dirname "$0")/../../../../../../.." && pwd)/state
echo "mvn argv: $*" >> "$ST/mvn.log"; echo "mvn pwd: $(pwd)" >> "$ST/mvn.log"; echo "mvn uid: $(cat "$ST/unit-uid")" >> "$ST/mvn.log"; env | sort | sed 's/^/mvn env: /' >> "$ST/mvn.log"
m2=$(echo "$*" | sed 's/.*-Dmaven.repo.local=\([^ ]*\).*/\1/'); echo "mvn m2 entries: $(ls -A "$m2" | wc -l)" >> "$ST/mvn.log"
[ -f "$ST/mvn-sleep" ] && { echo started > "$ST/mvn-started"; exec sleep 3600; }
[ -f "$ST/mvn-fail" ] && { echo "BUILD FAILURE" >&2; exit 1; }
tip=$(echo "$*" | sed 's/.*-Dtemper.tip=\([0-9a-f]*\).*/\1/')
h() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }
mkdir -p v2/temper-agent/target v2/temperd/target/release
echo "agent $tip" > v2/temper-agent/target/agent-$tip.tar
echo "$(h v2/temper-agent/target/agent-$tip.tar)  agent-$tip.tar" > v2/temper-agent/target/agent-$tip.tar.sha256
echo "zip $tip" > v2/temperd/target/release/temperd-terra.zip
echo "$(h v2/temperd/target/release/temperd-terra.zip)  temperd-terra.zip" > v2/temperd/target/release/RELEASE-$tip.sha256
[ -f "$ST/mvn-hardlink" ] && ln v2/temper-agent/target/agent-$tip.tar "$ST/hardlinked-artifact"
[ -f "$ST/mvn-symlink" ] && { rm v2/temperd/target/release/temperd-terra.zip; ln -s /etc/passwd v2/temperd/target/release/temperd-terra.zip; }
exit 0
EOF
chmod 755 "$TOOLS/apache-maven-t/bin/mvn"
# ---- fake LIB scripts
cat > "$UPD/install/temper-install" <<'EOF'
#!/usr/bin/env python3
import os, sys
here = os.path.abspath(__file__)
root = here.split("/usr/local/lib/temper-v2")[0]
st = os.path.join(os.path.dirname(root), "state")
open(st + "/install.log", "a").write("temper-install " + " ".join(sys.argv[1:]) + "\n")
if sys.argv[1] == "controller":
    tip = sys.argv[sys.argv.index("--tip") + 1]
    link = root + "/srv/temper/controller"
    if os.path.lexists(link): os.remove(link)
    os.symlink("controller-0000" if os.path.exists(st + "/controller-link-wrong") else "controller-" + tip, link)
sys.exit(4 if os.path.exists(st + "/install-fail-" + sys.argv[1]) else 0)
EOF
cat > "$UPD/install/agent-install" <<'EOF'
#!/bin/sh
ST=$(cd "$(dirname "$0")/../../../../../.." && pwd)/state
echo "agent-install $* HOME=$HOME XDG=$XDG_RUNTIME_DIR" >> "$ST/install.log"
tip=$(echo "$*" | sed 's/.*--live \([0-9a-f]*\).*/\1/')
[ -f "$ST/agent-link-wrong" ] && tip=0000
cur=$(readlink "$HOME/.temper/agent" 2>/dev/null || true)
mkdir -p "$HOME/.temper"; rm -f "$HOME/.temper/agent"; ln -s "agent-$tip" "$HOME/.temper/agent"
# the restart and what agent-install says of it ("did: restart" only for an installed agent, "did: enable --now" always, as the real one). Switches in state/:
# no-restart (an idempotent rerun), first-install (unit not loaded before: a start, not a restart), restart-same-id (says restart, the ID stays), silent-restart (the ID changes, nothing said),
# inv-empty-after (the ID is unreadable afterwards), no-started (the user manager logs no Started line)
say=0 newid=0
# as the real one: the agent restarts when the link moved (an installed agent at the same tip is left alone, so a second run restarts nothing)
[ ! -f "$ST/no-restart" ] && [ "$cur" != "agent-$tip" ] && { say=1; newid=1; }
# as systemd: `enable --now` of a STOPPED agent starts it, a new InvocationID (the ID of a stopped unit is kept); no-start = says so, but no start happens (the ID stays)
[ -f "$ST/agent-stopped" ] && [ ! -f "$ST/no-start" ] && newid=1
[ -f "$ST/first-install" ] && { say=0; newid=1; echo loaded > "$ST/load-agent"; }
[ -f "$ST/restart-same-id" ] && { say=1; newid=0; }
[ -f "$ST/silent-restart" ] && { say=0; newid=1; }
rm -f "$ST/agent-stopped"; echo "agent-install restart" >> "$ST/agent.log"
echo "did: enable --now temper-agent.service"
[ $say = 1 ] && echo "did: restart temper-agent.service"
if [ $newid = 1 ]; then
  n=$(cat "$ST/inv-seq" 2>/dev/null || echo 1); n=$((n+1)); echo $n > "$ST/inv-seq"; echo "inv-$n" > "$ST/inv-agent"
  [ -f "$ST/no-started" ] || echo "Dec 13 systemd[88]: MESSAGE_ID=39f53479d3a045ac8e11786248231fbf USER_UNIT=temper-agent.service Started temper-agent.service" >> "$ST/journal"
fi
[ -f "$ST/inv-empty-after" ] && : > "$ST/inv-agent"
# what the agent logs after the cursor was taken (the test's script of the restart gap and the new process)
[ -f "$ST/journal-after" ] && cat "$ST/journal-after" >> "$ST/journal"
exit 0
EOF
chmod 755 "$UPD/install/temper-install" "$UPD/install/agent-install"
# ---- fake tools
w() { { echo '#!/bin/sh'; echo 'PATH=/usr/bin:/bin:/usr/sbin:$PATH'; sed 1d; } > "$T/$1"; chmod 755 "$T/$1"; }
w useradd <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd); for a; do n=$a; done
uid=$(cat "$D/state/useradd-uid" 2>/dev/null || echo 61000)
echo "useradd $*" >> "$D/state/tools.log"
echo "$n:x:$uid:$uid::/nonexistent:/usr/sbin/nologin" >> "$D/root/etc/passwd"
EOF
w userdel <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd)
echo "userdel $*" >> "$D/state/tools.log"; echo userdel >> "$D/state/timeline.log"
[ -f "$D/state/userdel-fail" ] && exit 8
[ -f "$D/state/userdel-sleep" ] && { echo started > "$D/state/userdel-started"; sleep 3; }
grep -v "^$1:" "$D/root/etc/passwd" > "$D/root/etc/passwd.new"; mv "$D/root/etc/passwd.new" "$D/root/etc/passwd"
EOF
w getent <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd)
if [ $# -eq 1 ]; then cat "$D/root/etc/passwd"; exit 0; fi
grep "^$2:" "$D/root/etc/passwd" || exit 2
EOF
w id <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd)
gid=$(grep "^$2:" "$D/root/etc/passwd" | cut -d: -f4)
echo "$gid $(cat "$D/state/groups-extra" 2>/dev/null)" | sed 's/ *$//'
EOF
w systemd-run <<'EOF'
#!/bin/sh
# the unit manager of the fake host: logs the whole request, runs the command as the unit's User= (recorded in state/unit-uid: root, 0, when the request has no User=)
# in its WorkingDirectory= (/ when absent) in the background, so a killed client leaves the "unit" running until `systemctl kill|stop <unit>`
D=$(cd "$(dirname "$0")/.." && pwd)
echo "systemd-run $*" >> "$D/state/tools.log"
unit=; user=; wd=/
while [ $# -gt 0 ]; do case "$1" in
  --unit=*) unit=${1#--unit=}; shift;;
  -p) case "$2" in User=*) user=${2#User=};; WorkingDirectory=*) wd=${2#WorkingDirectory=};; esac; shift 2;;
  --*) shift;;
  *) break;;
esac; done
uid=0; [ -n "$user" ] && uid=$(grep "^$user:" "$D/root/etc/passwd" | cut -d: -f3)
echo "$uid" > "$D/state/unit-uid"
mkdir -p "$D/state/units"
( cd "$wd" && exec "$@" ) &
pid=$!
echo "$pid" > "$D/state/units/$unit"
wait "$pid"; rc=$?
rm -f "$D/state/units/$unit"
exit $rc
EOF
w pgrep <<'EOF'
#!/bin/sh
exit 1
EOF
w chown <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd); echo "chown $*" >> "$D/state/tools.log"
EOF
w kill <<'EOF'
#!/bin/sh
exit 0
EOF
w curl <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd); echo "curl $*" >> "$D/state/tools.log"
[ -f "$D/state/curl-fail" ] && exit 7; exit 0
EOF
w systemctl <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd)
# the agent's user unit: stop/start are logged in agent.log (a stopped agent is a state switch the fake agent-install clears, as the real enable --now starts it).
# As systemd, a stop keeps the InvocationID and only a start of a STOPPED unit issues a new one. accept-on-stop = <ticket id>: the agent accepts a ticket while it winds down, so an
# accept.json is in the book only AFTER the stop returned (a gate that reads the book before it stops misses it). book-unreadable-on-stop: the absent book becomes a link while the agent stops
case "$*" in *"--user"*"stop temper-agent.service") echo "agent stop" >> "$D/state/agent.log"; [ -e "$D/root/var/lib/temper-update/agent-stopped" ] && : > "$D/state/marker-at-stop"; : > "$D/state/agent-stopped"; [ -f "$D/state/stop-fail" ] && exit 1
    [ -f "$D/state/accept-on-stop" ] && { t="$D/root/home/temper/.temper/tickets/$(cat "$D/state/accept-on-stop")"; mkdir -p "$t"; : > "$t/accept.json"; }
    [ -f "$D/state/book-unreadable-on-stop" ] && ln -s elsewhere "$D/root/home/temper/.temper/tickets"; exit 0;;
  *"--user"*"start temper-agent.service") echo "agent start" >> "$D/state/agent.log"
    [ -f "$D/state/agent-stopped" ] && { n=$(cat "$D/state/inv-seq" 2>/dev/null || echo 1); n=$((n+1)); echo $n > "$D/state/inv-seq"; echo "inv-$n" > "$D/state/inv-agent"; }
    rm -f "$D/state/agent-stopped"; exit 0;;
  *"--user"*is-active*) echo "agent is-active" >> "$D/state/agent.log"; [ -f "$D/state/agent-stopped" ] && { echo inactive; exit 3; }; [ -f "$D/state/activity" ] && { cat "$D/state/activity"; exit 3; }; [ -f "$D/state/inactive" ] && { echo inactive; exit 3; }; echo active; exit 0;; esac
case "$1" in stop|kill) echo "systemctl $*" >> "$D/state/tools.log"; for a; do u=$a; done
  [ -f "$D/state/units/$u" ] || exit 5
  kill -KILL "$(cat "$D/state/units/$u")" 2>/dev/null; rm -f "$D/state/units/$u"; exit 0;; esac
# the user manager's read-only queries (the gate's InvocationID read before its stop) are not the install's
case "$*" in *"--user"*"show -p InvocationID"*) echo "query $*" >> "$D/state/query.log";; *) echo "systemctl $*" >> "$D/state/install.log";; esac
case "$*" in *is-active*) [ -f "$D/state/inactive" ] && { echo inactive; exit 3; }; echo active;; *"show -p InvocationID"*) [ -f "$D/state/inv-unreadable" ] && { echo "Failed to connect to bus" >&2; exit 1; }; cat "$D/state/inv-agent";; *"show -p LoadState"*) cat "$D/state/load-agent";; *"show -p MainPID"*) case "$*" in *--user*) cat "$D/state/pid-agent";; *) cat "$D/state/pid-temperd";; esac;; esac
exit 0
EOF
w runuser <<'EOF'
#!/bin/sh
D=$(cd "$(dirname "$0")/.." && pwd)
# install.log records the runuser of the INSTALL (agent-install); the user-manager queries (systemctl --user: the drain gate's stop/start/is-active, the load state, the InvocationID) are in agent.log's and the tools' own lines
case "$*" in *systemctl*) ;; *) echo "runuser $1 $2" >> "$D/state/install.log";; esac
shift 3; exec "$@"
EOF
w journalctl <<'EOF'
#!/bin/sh
# state/journal is the whole journal, one line per entry; a cursor is the number of lines before it. Matches AND: _PID=n needs "[n]" in the line, FIELD=VALUE needs it verbatim, _UID is not modelled.
D=$(cd "$(dirname "$0")/.." && pwd); J=$D/state/journal; P=; C=; SHOW=; M=
for a in "$@"; do case "$a" in
  _PID=*) P=${a#_PID=};; --after-cursor=*) C=${a#--after-cursor=};; --show-cursor) SHOW=1;;
  MESSAGE_ID=*|USER_UNIT=*) M="$M $a";;
  _UID=*|-b|-n0|--no-pager) ;;
  *) echo "fake journalctl: unknown argument $a" >&2; exit 2;;
esac; done
if [ -n "$SHOW" ]; then echo "-- cursor: $(wc -l < "$J" | tr -d ' ')"; exit 0; fi
tail -n +$(( ${C:-0} + 1 )) "$J" 2>/dev/null | while IFS= read -r l; do
  [ -z "$P" ] || case "$l" in *"[$P]"*) ;; *) continue;; esac
  ok=1; for m in $M; do case "$l" in *"$m"*) ;; *) ok=;; esac; done; [ -n "$ok" ] && echo "$l"
done
exit 0
EOF
echo 4242 > "$ST/pid-temperd"; echo 4343 > "$ST/pid-agent"; echo inv-1 > "$ST/inv-agent"; echo loaded > "$ST/load-agent"; : > "$ST/journal"
# ---- the remote
G="git -c user.name=t -c user.email=t@t -c commit.gpgsign=false"
W=$D/seed; mkdir -p "$W"; git init -q --initial-branch=main "$W"
# the "pragmatica" remote: one commit (the terra pin) under the archive tag the script fetches
TW=$D/terra-seed; mkdir -p "$TW"; git init -q --initial-branch=main "$TW"; echo terra > "$TW/t"; ( cd "$TW" && git add -A && $G commit -q -m terra && $G tag -a -m t archive/temper-v2-terra-$(git rev-parse HEAD | cut -c1-12) )
PIN=$(git -C "$TW" rev-parse HEAD); git clone -q --bare "$TW" "$D/terra.git"
commit() { mkdir -p "$W/ops/v2/provision" "$W/v2/ci"; cp "$(dirname "$0")/fake-terra-build.sh" "$W/v2/ci/terra-build.sh"; chmod 755 "$W/v2/ci/terra-build.sh"; cp "$(dirname "$0")/fake-provision" "$W/ops/v2/provision/temper-provision"; chmod 755 "$W/ops/v2/provision/temper-provision"
  echo "$PIN" > "$W/v2/ci/terra-pin"; echo "$1" > "$W/v2/pom.xml"; ( cd "$W" && git add -A && $G commit -q -m "$1" && git rev-parse HEAD ); }
c1=$(commit one); git -C "$W" checkout -q -b side; s1=$(commit side); git -C "$W" checkout -q main; c2=$(commit two)
git clone -q --bare "$W" "$D/remote.git"
printf 'base=%s\nmain=%s\nside=%s\npin=%s\n' "$c1" "$c2" "$s1" "$PIN" > "$D/shas"
# the running processes' evidence the verify step reads (proc is under the fake root)
mkdir -p "$R/proc/4242" "$R/proc/4343"; ln -s "/srv/temper/controller-$c2" "$R/proc/4242/cwd"
# maps lines in the kernel's shape: address perms offset dev inode path (the path is the 6th field)
for c in $c1 $c2; do echo "7f0000000000-7f0000001000 r--s 00000000 fd:01 1234 /srv/temper/controller-$c/lib/x.jar" >> "$R/proc/4242/maps"; echo "7f0000000000-7f0000001000 r--s 00000000 fd:01 1235 /home/temper/.temper/agent-$c/agent.jar" >> "$R/proc/4343/maps"; done
uid=$(id -u)
printf '{"root": "%s", "tools": "%s", "uid": %s, "foreign": [], "remote": "%s", "terra_remote": "%s", "ready_seconds": 2}\n' "$R" "$T" "$uid" "$D/remote.git" "$D/terra.git" > "$D/seam.json"
if [ "$mode" = premirror ]; then
  mkdir -p "$R/var/lib/temper-update"; git init -q --bare --initial-branch=main "$R/var/lib/temper-update/temper.git"
  git --git-dir="$R/var/lib/temper-update/temper.git" fetch -q --no-tags "$D/remote.git" +refs/heads/main:refs/heads/main
fi
chmod -R go-w "$R"
