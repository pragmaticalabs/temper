# Rehearsal-host checks for the cutover scripts (fixlist B6 item 10, as C-BB-AETHER-HUMAN rules them)

The scripts are proven against fakes only (`v2/ops-tests/src/test/resources/cutover-fakes/fake-tool`, written from man pages: [unverified]
against a real host). Before bigboy, run v1-stop (DRY, then --live) and temper-rollback on the rehearsal host (plan section 3 step 0) and
confirm each line below. A check that disagrees is a finding for the fake, not a pass.

## What step 2 does and does not do (the stop list is the ruling's, nothing else)
- Stops and disables aether's user units kiln.service, temper-controller.service, bb-co-gc.timer, bb-co-gc-pressure.timer and
  temper-alarm.timer; the system bb-jdk-update.timer; stops the containers kiln-pg and temper-pg (restart policy no).
- The services those timers start (bb-co-gc.service, bb-co-gc-pressure.service, temper-alarm.service, bb-jdk-update.service) are stopped when active
  (stop only: no disable, not recorded), and the final check is RED while one is still active. Confirm each timer's `systemctl show -p Triggers` on the host.
- No usermod, passwd, gpasswd, loginctl, crontab, atrm, pkill: aether stays the owner's login account. Confirm `v1-stop` DRY prints none.
- The only write under ~aether is the enable links of the five user units (`~aether/.config/systemd/user/*.wants/`): confirm with
  `find ~aether -newer <record>` after --live that nothing else changed.

## Real-host behaviours the fakes assume
- User manager: `systemctl --user --machine=aether@.host show|list-*|stop|disable|enable|start` reaches aether's own manager, and disable of
  a user unit removes the link under ~aether made by aether's manager (timers in timers.target.wants). Retries: 5 x CUTOVER_WAIT.
- `systemctl show -p ExecStart` prints `{ path=/x ; argv[]=... }` (the final check takes the path and WorkingDirectory of the stopped units that
  lie under ~aether as "v1's directories"); `ps -eww -o pid=,args=` lists every process with pid then the command line. [guess: v1's processes
  are the ones whose command line has a word under those directories. A v1 process started from elsewhere is not seen.]
- docker: `docker ps -a --format '{{.Names}}'` lists names; `docker inspect -f '{{.State.Status}}|{{.HostConfig.RestartPolicy.Name}}|
  {{.HostConfig.RestartPolicy.MaximumRetryCount}}'` prints these three fields; `docker update --restart=on-failure:5` keeps the count;
  `docker stop` stops a restarting and a paused container; `docker pause` after `docker start` restores a paused one.
- The census lists every enabled or active unit that runs as aether (system units by resolved uid, timers through their service, every unit of
  the user manager): the ones not in the stop list are REPORTED and left alone [guess: the owner's desktop user manager holds many units;
  the owner may prefer REFUSE for system units].
- root-io `host-read` runs the tool by absolute path (/usr/bin/systemctl, docker, ps, id) with a fixed environment; a missing tool is UNREADABLE.
- After rollback the record is `v1-record.rolled-back.<time>` plus a one-line tombstone in `v1-record` (root-io has no rename or delete): a second
  rollback finds no record, a second v1-stop is allowed. [guess]
- G-S4, slot-unfilled (C-QUEUE-CONVOY): with one free slot on the rehearsal host and 200 WAITING tickets queued behind it, a ticket starts within 10 s of
  the slot freeing (measure p50/p90/max from the three poll instants: slot released, offer in the answer, `running[]` in the answer), and `temper alarms`
  shows no `slot-unfilled(<host>)`. Then stop the polls of that host for 35 s with the slot free and a waiting ticket (waiting more than 30 s):
  `slot-unfilled(<host>)` opens by 40 s and closes within one period of the poll resuming. A check that disagrees is a finding for the test, not a pass.
  [unverified until run on the rehearsal host; the alarm's reference for "free for 30 s" is the age of the host's last poll, a guess recorded at `Alarms.SLOT_UNFILLED`]

## Trust (item 5, root-io)
- Install the cutover scripts, lists and ../lib/root-io under /usr/local/lib/temper-v2/ (C-V2-LAYOUT), root-owned and not group/other-writable
  along the whole chain; `namei -l /usr/local/lib/temper-v2/cutover/v1-stop` shows it. The scripts refuse otherwise (exit 1, nothing changed).
- The record directory and file are root-owned 0700/0600: root-io refuses any other owner or a group/other-writable component.

## Follow-ups of the first verifier round (v246a, ACCEPT with these): each is settled by the rehearsal host, not by the fakes
- F1, templates: the census asks `systemctl show` only for real unit names; template names from `list-unit-files` (getty@.service, user@.service) are dropped, instances stay (a fake pins it). Settle: `v1-stop --census` on the host prints and exits 0, and `systemctl show getty@.service` there confirms why templates are skipped.
- A5, directory, not binary: "v1's directories" are the unit's WorkingDirectory and the directory of its ExecStart binary, so an owner process that runs from a shared directory (~/bin, ~/.local/bin) is a false RED after the acts, and v1-stop cannot be rerun (the record exists): rollback or archive by hand. Settle: `systemctl show -p ExecStart -p WorkingDirectory` of the six units; if a directory is shared with the owner's tools, narrow the list to the binaries.
- A3, transient ActiveState: a record taken while a unit is activating, auto-restarting or deactivating can never equal the state read after the rollback (only containers are normalised), so that rollback is RED and never archives. Settle: `systemctl show -p ActiveState` of the six units is active or inactive when v1-stop starts; if one flaps, stop it by hand first.
- F9, alias: a list name that is an Alias= is disabled as the alias, and the rollback's `enable <alias>` may then fail (RED). Settle: the census output names each of the six units by its own name; `list-unit-files` shows none of them as `alias`.
- Empty record: an empty or garbage record counts as a record, so a rollback of it restores nothing, stops v2 and archives; v1-stop refuses it. Only a hand edit makes one (root-io writes atomically). Settle: confirm nobody edits /var/lib/temper-cutover/v1-record between step 2 and a rollback.
- Paused container, rerun: after a RED rollback the record stays, and a rerun runs `docker start` on a container that is already paused, which docker may refuse (a RED loop). Settle: with kiln-pg paused before v1-stop, interrupt the rollback after r10 and rerun; record what real docker answers to `docker start` on a paused container.
- PATH and /usr/bin: reads call /usr/bin/<tool> by absolute path (a missing one is UNREADABLE, REFUSE); acts (`systemctl`, `docker`) use root's PATH, so docker in /usr/local/bin or snap makes reads and acts hit different binaries. Settle: `command -v systemctl docker ps id` as the owner's root command prints /usr/bin/* for all four.
- Linger advice: the REFUSE for an unanswering user manager tells the owner to enable linger; the scripts never do. Settle: `loginctl show-user aether -p Linger` on the host and the owner's wording of the advice.
- F3 (this round): the timers' services are stopped and checked, see the first section; the timers re-fire them after a rollback.

## One generation of the key set (C-V268-R1 F1; temper-keys, PR #268): rows for the rehearsal host, NOT run in CI
Dependency: `temper-keys check` stops a service only where a unit or installer calls it. Those calls are merged by three other lanes: gap5a (temperd.service
`ExecStartPre=+... check controller` and its install preflight), tun-a (temper-tunnel@.service, the same line and its preflight), gap4 (`check agent` in the agent's
USER unit, no `+`, so it runs as uid temper). THIS ROW REFUSES (is NOT RUN, not skipped) while any of the three is unmerged: read the three units in the tree at
the rehearsal head and quote the `ExecStartPre` line of each.
- Mixed set refused at a real start: on the host with generation one placed and its units running, stop them; run `place --host <host> --live TIP` with a NEW tar under
  `timeout -s KILL` after its third write (or `kill -KILL` from a second shell once `/etc/temper/keys.gen` reads `switching`); `systemctl start temperd`,
  `temper-tunnel@<host>` and `systemctl --user --machine=temper@.host start temper-agent` each FAIL at their `ExecStartPre` (`systemctl status` names it); then re-run the
  same `place --host <host> --live` and the same three starts succeed. Evidence: the three failing statuses, `check controller` rc 1, then rc 0 and one generation id.
- Group-only reader: `sudo -u temper LIB/install/temper-keys check agent` exits 0 (agent.env root:temper 0640, keys.gen 0644, no root), and `sudo -u temper ... check controller` is
  refused or unreadable (the 0600 files are root's), which is why the controller and tunnel units use `ExecStartPre=+`.
- Password rotation on r2 (real docker and postgres; C-V268-R1 F2 (ii), needs the gap5a launcher merged: the row REFUSES, is NOT RUN, while it is not): with generation one placed, temper2-pg initialised and temperd connected, `place --live` a NEW tar; start temperd: it REFUSES (the launcher names the generation mismatch; `psql` with the new password fails and with the old one still connects). Run the runbook's ALTER step (RUNBOOK 5.3); start temperd: it connects. Evidence: the refusal text, then `PGPASSWORD=<new> psql -h 127.0.0.1 -p 55442 ... -c 'select 1'` rc 0 and the same with the OLD password rc != 0 (`password authentication failed`), then temperd's ready probe. Never print either password: compare by the exit codes.

## temperd and temper2-pg (C-STK-R1 3; `temper-install temperd` and `pg-record`, PR #280): rows for the rehearsal host, NOT run in CI
The operator CLI is the production caller; this row is what runs it on a real host. It needs temper-keys placed (one generation) and the controller installed.
- Install: `temper-install temperd --tip <TIP> --java-home <JDK 25>` DRY (plan: preflight, user, pg, unit, start), then `--live`. Evidence: `getent passwd temperd` (a system uid,
  nologin, locked), `docker inspect -f '{{.Config.Image}} {{json .HostConfig.PortBindings}}' temper2-pg` is root-io's pinned digest on `127.0.0.1:55442` (never 55432),
  `systemctl show -p User,Restart,RestartSec,MemoryMax temperd` reads `User=temperd`, `Restart=on-failure`, `RestartSec=5s` and the derived figure, and the health URL answers.
  A rerun prints SKIP for every step.
- Restart on failure: `kill -9` the unit's main pid (`systemctl show -p MainPID --value temperd`); within 10 s `systemctl is-active temperd` is `active` with a new pid.
  `systemctl stop temperd` then stays stopped (on-failure, not always). Restart it before the next row.
- Refusals: `temper-install temperd --pg-image <any> ...` is a usage error (rc 2); root-io `host-exec -- /usr/bin/systemctl stop sshd.service` and
  `host-exec -- /usr/bin/docker start temper-pg` are REFUSED (rc 12) with nothing run.
- pg-record: after the ALTER ROLE step of the pg rotation runbook (`temper-install --help`), `temper-install pg-record` DRY then `--live`: `/etc/temper/temper2-pg.gen` holds
  keys.gen's generation; a second `--live` prints SKIP; `temper-install temperd --live` then passes its generation check.

## Roll-forward after the switch (G-S1', O-1207-SWITCH: a bigboy build installs through #269's check and the system restarts)
After the cutover there is no v1 queue to make the release file, so the recovery is roll-forward: build v2 on bigboy, install it, restart. The install keeps its provenance check; it is not bypassed.
- Build, on bigboy, outside the queue, in a CLEAN checkout of the commit TIP (`git status --porcelain --untracked-files=no` empty; the build refuses a dirty tree):
  `mvn -B -f v2/pom.xml clean verify` (the temperd pom runs v2/temperd/release-sha256.sh in the verify phase). It leaves `v2/temperd/target/release/temperd-terra.zip` and
  `RELEASE-<TIP>.sha256` (`<sha256>  temperd-terra.zip`), the same files a queue build makes. Confirm `<TIP>` equals `git rev-parse HEAD` of that checkout.
- Hand-over: the owner copies both files into a root-owned `/srv/temper/incoming/<TIP>/` (every component root-owned, not group/other-writable: root-io's trust walk) and
  states the zip's sha256 from the build's own output, read on bigboy, not from the copied file.
- Install on the controller host: `temper-install controller /srv/temper/incoming/<TIP>/temperd-terra.zip --sha256 <hex> --tip <TIP>` DRY, then `--live`. Confirm the DRY plan
  shows controller-dir DO and controller-link DO; after --live `readlink /srv/temper/controller` is `controller-<TIP>` and `ls -lR /srv/temper/controller-<TIP>` is root-owned, a-w.
  A rerun prints `skip controller-dir`. Refusals to try once: one byte changed under application/ of the installed directory; a RELEASE file naming another sha (both must REFUSE with the link unmoved).
- Restart: `systemctl restart temperd.service` [guess: the unit name and that it follows the controller link; settle on the rehearsal host with `systemctl cat temperd.service`], then
  `systemctl is-active temperd.service` is `active` and the controller answers its health check. [unverified: needs the real host]
- Same for a failed install: rc 4 leaves the link where it was; the previous `controller-<OLD TIP>` still runs.

## Honest limits
- aether is root-equivalent by the owner's choice, like root: a compromise of the owner's session on bigboy reaches v2 (C-BB-AETHER-HUMAN).
- The final check proves that no v1 unit is active or enabled and that no process runs from v1's directories. It does NOT prove that no process
  runs as aether, and it cannot see a v1 process whose command line names nothing under those directories.
- Root starting a v1 unit after the check: root is trusted.
- A unit enabled both persistently and in /run is recorded `enabled`: the rollback restores the persistent link only.
