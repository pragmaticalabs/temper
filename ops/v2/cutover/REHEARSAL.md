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

## Honest limits
- aether is root-equivalent by the owner's choice, like root: a compromise of the owner's session on bigboy reaches v2 (C-BB-AETHER-HUMAN).
- The final check proves that no v1 unit is active or enabled and that no process runs from v1's directories. It does NOT prove that no process
  runs as aether, and it cannot see a v1 process whose command line names nothing under those directories.
- Root starting a v1 unit after the check: root is trusted.
- A unit enabled both persistently and in /run is recorded `enabled`: the rollback restores the persistent link only.

## The v2 agent's user unit (F5, C-INSTALL-PLAN): each is settled by the rehearsal host, not by the fakes
- v2-units line `temper-user temper-agent.service`: temper-rollback stops it, then disables it, through `systemctl --user --machine=temper@.host` (uid temper's own manager). Settle [guess]: with the agent active on r1, `temper-rollback --live` leaves `systemctl --user --machine=temper@.host show -p ActiveState -p UnitFileState temper-agent.service` at `inactive` / `disabled`, and `disable --now` as one act would do the same (the script uses two acts).
- A temper manager that does not answer, while the account exists, REFUSES before any act (an enabled agent returns with its manager). Settle [guess]: stop the manager on r1 (no linger, no session) and confirm the REFUSE text; whether bigboy's temper manager is up without a session depends on linger, which the install owns.
- No account `temper` on the host: the line is skipped with a note (a host that never had v2).
- After the rollback: `systemctl list-units 'temper*'` and `systemctl --user --machine=temper@.host list-units 'temper*'` show nothing v2 active.
