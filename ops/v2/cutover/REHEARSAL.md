# Rehearsal-host checks for the cutover scripts (fixlist B6 item 10, as C-BB-AETHER-HUMAN rules them)

The scripts are proven against fakes only (`temper-dist/src/test/resources/cutover-fakes/fake-tool`, written from man pages: [unverified]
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

## Trust (item 5, root-io)
- Install the cutover scripts, lists and ../lib/root-io under /usr/local/lib/temper-v2/ (C-V2-LAYOUT), root-owned and not group/other-writable
  along the whole chain; `namei -l /usr/local/lib/temper-v2/cutover/v1-stop` shows it. The scripts refuse otherwise (exit 1, nothing changed).
- The record directory and file are root-owned 0700/0600: root-io refuses any other owner or a group/other-writable component.

## Follow-ups of the first verifier round (v246a): each is settled by the rehearsal host, not by the fakes
- A5, a directory is not a binary: "v1's directories" include the directory of each ExecStart binary, so any other process whose command line names a file in that directory is a false RED in the final check. Settle: after --live on the rehearsal host, `ps -eww -o pid=,args=` must show RED only for v1's own processes; if a shared directory (~aether/bin) makes the owner's tools match, narrow the directory list to WorkingDirectory.
- A3, transient ActiveState: the final check counts only active, activating and reloading as on, so a unit still `deactivating` would pass. Settle: confirm that `systemctl show -p ActiveState` read right after a returned `systemctl stop` says inactive or failed for the six units and the four timer services, never `deactivating`.
- F9, alias: `props` keys its lines by the position of the name asked for, so an alias keeps the name asked. Settle: `systemctl show` of two names, one an alias (`list-unit-files` state `alias`), returns one block per name in argument order on the real systemd (the fake assumes it).
- Empty record: a record with no line but comments counts as no record (rolled back), so a rollback refuses it. Settle: confirm v1-stop never leaves one (nothing to stop REFUSES before the record is written) and that after a real rollback a second `temper-rollback` finds no record and a second v1-stop is allowed.
- Paused container, rerun: after a RED rollback the record stays and the rerun does `docker start` and `docker pause` again. Settle: with kiln-pg paused before v1-stop, interrupt the rollback after r10b and rerun it; record what real docker answers to `docker start` and `docker pause` on an already paused container (the rerun must end green, or the act must be made idempotent).
- PATH and /usr/bin: reads call /usr/bin/<tool> by absolute path (a missing tool is UNREADABLE), acts (`systemctl`, `docker`) run the tool found on root's PATH. Settle: `command -v systemctl docker ps id` as the owner's root command prints /usr/bin/* for all four; if docker is elsewhere, the reads REFUSE before any act.
- Linger advice text: the REFUSE for an unanswering user manager tells the owner to log in as aether or enable linger; the scripts never do either. Settle: `loginctl show-user aether -p Linger` on the host (aether is the owner's account, normally logged in, so the manager answers) and the owner's wording of the advice.

## Honest limits
- aether is root-equivalent by the owner's choice, like root: a compromise of the owner's session on bigboy reaches v2 (C-BB-AETHER-HUMAN).
- The final check proves that no v1 unit is active or enabled and that no process runs from v1's directories. It does NOT prove that no process
  runs as aether, and it cannot see a v1 process whose command line names nothing under those directories.
- Root starting a v1 unit after the check: root is trusted.
- A unit enabled both persistently and in /run is recorded `enabled`: the rollback restores the persistent link only.
