# v2 rehearsal runbook (bigbang-plan section 3 step 0; C-PROD-PATH, 2026-12-07)

One day, one fresh cloud host, v2 end to end. Written from main a6a1f9472 and the plan; every command below was read from a script header or the code,
never invented. Where a script or flag does not exist the line says `GAP-n` (the list is at the end; the CTO's rulings of 2026-12-07, C-RUNBOOK-GAPS, are folded in). Every other unknown is a `[guess]` with what settles it.

Overrides applied (they govern over the plan's stale text): C-BB-AETHER-HUMAN (no lock, linger change or pkill at step 2), C-V2-LAYOUT (`/usr/local/lib/temper-v2/...`),
C-134N 2 (no hosts.map), C-FAST-P3A (replaces P3), C-V210-NOIMPORT, C-REQUIRED-HOST.

Reference checklists (cited by item number, not copied):
- R-C = `ops/v2/cutover/REHEARSAL.md` (on main, #246): sections "What step 2 does", "Real-host behaviours", "Trust", the nine v246a follow-ups (F1, A5, A3, F9, empty record, paused container, PATH, linger, F3), "Honest limits".
- R-P = `ops/v2/provision/REHEARSAL.md` (#247, branch `feat/v2-bb-provision-2`): items 1-18.

Notation. Roles: OWNER-ROOT = the owner's root command on the rehearsal host; CTO = the CTO session (with-hcloud, reads); LEAD = the temper lead; TEMPER = uid `temper` on the host.
Evidence root `EV` = `~/temper-wt/rehearsal/<UTC date>/` on the Mac [guess: the path; the CTO may name another]. Each step writes `EV/NN-<name>.txt` holding the command line, the exit code and the output.
Red = the step's own red column; any red stops the day at that step, is fixed and re-run (C-V2-BIGBANG), and the fix commit is named in the evidence file.

## 0. Preconditions (refuse to start while any is false)

0.1 Head. Pick the rehearsal head `H` = a commit of `main` containing every PR in 0.3. `git -C <tree> rev-parse H` goes in `EV/00-head.txt`.
0.2 Empty registers (C-V219-F3, C-REQUIRED-HOST). At `H`:
- `grep -v '^#' ops/v2/gate/rows/required-host.tsv | grep -c .` prints `0` (the file holds zero rows).
- `v2/temper-agent/src/main/resources/org/pragmatica/temper/v2/agent/pending-seams.tsv` holds no entry tagged REQUIRED.
- FIRST ROW: NoUnwiredSeamsArchTest green at `H`, run on a build host (never the Mac): the arch-tests module of the `v2` reactor, filtered to `NoUnwiredSeamsArchTest`. [guess: exact `-pl`; settle: `v2/arch-tests/pom.xml` and the host wrapper `bb-build`.] Red = any REQUIRED entry, or the test red. A red refuses the rehearsal before the agent starts.
Who: LEAD runs 0.2; CTO reads. Evidence: `EV/00-registers.txt`.
0.3 Merged first (named by subject; numbers where they exist). [unverified: merge state is read today only for #247, which is OPEN]
- #247 `feat: temper-provision on root-io (provisioner conversion, per-host terms, ledger values)`.
- The per-host terms files for `cloudbb-r1` (`ops/v2/provision/terms/cloudbb-r1.toml`; leaves the required-host row `terms`) and the terms/loader PRs (`feat/v2-t1-terms` family).
- seed-host (S2's script; `ops/v2/provision/seed-host`, executable; the provisioner refuses a commit without it, R-P 17). GAP-1 (open work item).
- The CLI `mutate` verb (GAP-6, C-RUNBOOK-GAPS): a precondition PR on the prod path (level B). Without it step 11 is NOT RUN.
- oomd-dropins (`ops/v2/provision/oomd-dropins`; leaves the row `oomd-dropins`; the C7 acts refuse 83 without it).
- Drift.read wiring (the REQUIRED seam; with SourceWorkspace.fromSha and SourceGate.run, folded into #213 per C-REHEARSAL-GAP-LANES).
- LOGLANE part 1 only (C-LOGLANE-SPLIT: the controller's log route and the CLI `log`; today `temper log` answers usage "the controller serves no log route yet"). Lane close/reopen moves to after cutover: `lane --close` stays refused with exit 30 (pinned), and no step of this runbook uses lane close or reopen.
- The `<state>/out/` required-host row (F7) and the out/<id> collection (F4), the one follow-up PR of C-V213 round 2.
- The pre-rehearsal gate C-V210-ACCEPT: temperd logs every 5xx cause and every alarm raised to stderr: DONE by #228 (bc6999b99, `v2/temperd/src/main/java/org/pragmatica/temper/v2/temperd/fault/FaultLog.java`); the rehearsal's journal row checks it (lead correction of GAP-2).
- The source-bundle WP (C-S5M-VERBS: `temper build` submits a bundle, never curl) and #214's routed verbs.
Red = any of these not on `H`.
0.4 Cost guard. EUR 25/day cap; the host is created and destroyed by CTO through `with-hcloud` only (no token in the shell; never re-export it).

## 1. The host

1.1 Create (C-RUNBOOK-GAPS GAP-3, RULED). CTO, through `with-hcloud` only: first `with-hcloud hcloud server describe cloudbb-9` and copy its server type, location and ssh key; then `with-hcloud hcloud server create --name cloudbb-r1 --type <cloudbb-9's> --location <cloudbb-9's> --ssh-key <cloudbb-9's> --image ubuntu-24.04` (ubuntu-24.04 gives bigboy's systemd 255.4-1ubuntu8 line, which the C rows read; it is NOT Debian). The exact argv is written into `EV/01-host.txt` BEFORE the run.
Expected: the host answers `ssh`; `cat /etc/os-release` says Ubuntu 24.04; `systemctl --version` is 255. Red: unreachable; not fresh (`getent passwd aether` succeeds: the provisioner refuses such a host); a systemd other than 255.
1.2 Record the start time and the day's running cost estimate in `EV/01-host.txt`; the day counts against the EUR 25/day cap (checked again at 1.3 and at the end).
1.3 Cleanup is step 17 (`with-hcloud hcloud server delete cloudbb-r1`, checked by `hcloud server list`) and is not optional: a host alive after the day is a red of the rehearsal.

## 2. Install the repo's v2 files on the host

2.1 GAP-4: there is no install step for the v2 artifacts (temperd, the agent jar and `job.sh`, the CLI, `temper-terms`, `temper-gate`, the cutover scripts, the `/usr/local/lib/temper-v2/` layout with root-owned chain). The lead reads packaging separately; this runbook starts at "files are at `/usr/local/lib/temper-v2/` and the jars at the paths the units name". Until then each step below names the repo path it expects the file to come from.
2.2 Trust check (R-C Trust): `namei -l /usr/local/lib/temper-v2/cutover/v1-stop` shows root-owned, not group/other-writable along the chain. Red: any other owner.

## 3. Provisioner and seed-host (OWNER-ROOT)

3.1 R-P items 1-8, 10-14, 18 are answered on this host BEFORE the live run (each is a place a fake stood in for a tool); record each answer in `EV/03-provision-checks.txt`.
3.2 Dry run: `/usr/local/lib/temper-v2/provision/temper-provision --src <git checkout of temper> --tip <H, 40 hex> --host cloudbb-r1 --digest <64 hex> --login-key <pubkey file>` (no `--live`).
Expected: every step prints SKIP, DO or REFUSE and its inverse; exit 0; nothing written. Red: exit 3 (REFUSE) or 2 (usage). `SUDO_USER` must name the owner's login user (not root, not temper).
`--digest`: [guess: the pinned fixture image digest; settle: the rows' `<D>` pin].
3.3 Live: the same argv plus `--live`. Order inside the run: provisioner steps, seed-host, the provisioner's ledger line LAST (R-P 16, 17). Expected: exit 0; `/etc/temper/provisioned` holds `temper <uid>` and `tpc <uid>` (R-P 11); `/etc/temper/admins` is root-only 0600 and empty (R-P 14); ledger last line is `<UTC> provision <md5 rows> <md5 terms> <md5 rows-at-tip> <H>`. Red: exit 3 or 4; a second `--live` run changes anything (rerun it once and diff).
3.4 R-P 9, 15-17 are read after the live run (seed-host's ledger line is line 1 and the provisioner's line 2 on a fresh host [guess; settle: the host]).
3.5 Seed-host's own invocation and argv: GAP-1 (no script in the tree; `ops/seed-host.sh` was v1's (removed from main; on branch v1-archive) [unverified: not read in full]).
Evidence: `EV/03-provision-dry.txt`, `EV/03-provision-live.txt`, `EV/03-ledger.txt` (`cat /etc/temper/ledger` [guess: path; settle: C-BB2-LEDGER-PATH]).

## 4. Controller with its own temper-pg (OWNER-ROOT, then CTO)

4.1 A NEW postgres container and volume for the controller DB, named `temper2-pg` [guess: the name, plan section 3 step 3]. On this fresh host there is no v1, so the name only has to differ from `temper-pg` for the rollback test in step 14. GAP-5: no script, unit or compose file creates it; the DB image, port, password handling and the temperd unit (`temperd.service`, its env: DB URL, agent keys, listen address) are not in the tree.
4.2 Start temperd: `temper-install temperd --tip <TIP> --java-home <JDK 25>` DRY, then `--live` (the system user `temperd`, `temper2-pg` on 127.0.0.1:55442 from the pinned image, `temperd.service` with `User=temperd` and `Restart=on-failure`, enabled and started; see `ops/v2/cutover/REHEARSAL.md`). After an ALTER ROLE of the pg rotation runbook: `temper-install pg-record --live`.
4.3 Check: `curl` of the read route the CLI uses, or `temper hosts` with the installed CLI (step 6) answers; the migrations apply once (a restart applies none). [guess: route names; settle: `v2/temperd/.../fleet`] Red: temperd exits, or answers 5xx with no `journalctl -u temperd` line (the C-V210-ACCEPT gate).
Evidence: `EV/04-controller.txt` (`systemctl status temperd`, `journalctl -u temperd -n 50`, `docker ps`).
4.4 The controller runs on the rehearsal host itself [guess: bigboy is still on v1; settle: the CTO wants the tunnel tested too, which needs a second fresh host and doubles the cost]. The tunnel is not rehearsed (C-BB-PLAN 5.2: it is tested at cutover step 6).

## 5. The agent (OWNER-ROOT installs, TEMPER runs)

5.1 Unit: `ops/v2/agent/temper-agent.service`, a user unit of uid `temper` under `temper.slice`. Files the unit names: `/etc/temper/agent.env` (K2's, the owner's: root:temper 0640, key and controller address; `agent-install` only checks its owner and mode, never opens it); written by `ops/v2/install/agent-install`, none by hand: `~temper/.temper/agent-limits.env` (`TEMPER_AGENT_XMX=<temper-terms derive agent xmx>`, `TEMPER_AGENT_GIT_MAX=<derive agent git_max>`), `~temper/.config/systemd/user/temper-git.slice` (`MemoryMax=<derive agent git_max>`, #567), `~temper/.config/systemd/user/temper-agent.service.d/10-limits.conf` (`MemoryMax=<derive agent memory_max>`), `~temper/.temper/agent/job.sh` (a link to the unpacked `agent-<TIP>.tar`). GAP-4: `agent-install --bundle agent-<TIP>.tar --sha256 <hex> [--live <TIP>]` is that installer (DRY by default; runs as uid temper, never root).
5.2 Start: `systemctl --user --machine=temper@.host enable --now temper-agent.service`. Expected: `ActiveState=active`; the controller lists the host (`temper hosts`); the ExecStartPre refusal fires when the drop-in is removed (try once: remove, start, expect refusal, restore). Red: starts without MemoryMax.
Evidence: `EV/05-agent.txt`.

5.3 Key rotation (G11, C-V268-R1; the rows below are NOT run in CI). `temper-keys gen NEWDIR --host bigboy` makes a new set (bigboy's own agent key inside bigboy.tar), then `temper-keys host NEWDIR <host>` once per other agent host (CTO 2026-12-10: one agent key PER HOST, the key's entry name is the host id; a second mint of a host is refused); `ssh -t siy@<bigboy> 'sudo LIB/install/temper-keys place --live TIP' < NEWDIR/bigboy.tar` moves every file of the controller set, stamped `/etc/temper/keys.gen`; each cloud host H gets its own `agent-H.tar` the same way (a rotation is a new set, so ALL hosts, in one sitting). Adding ONE host to the live set: `temper-keys host DIR H` on the owner's machine, place the rebuilt bigboy.tar, restart temperd (Terra reads the keys at launch only), then place `agent-H.tar` on H. Order: stop the units that read the files (temperd, temper-tunnel@*, the agents), place, `temper-keys check controller|agent` (rc 0 and the same generation line on the host), start. A `place` that was killed leaves the stamp `switching` and `check` refuses: re-run the same `place --live` command, then check. F2 (C-V268-R1 ruling (ii), fail-closed): the new tar changes the database password in `temper2-pg.pw` and `temperd.env`, but the postgres image applies `POSTGRES_PASSWORD_FILE` only when it first initialises pgdata, so the role keeps the OLD password. The temper2-pg launcher (lane-gap5a) records the `keys.gen` generation beside pgdata at init and REFUSES to start temperd while `keys.gen`'s generation differs from the recorded one. The rotation therefore has one more step, after `place --live` and before the units start: the owner runs `ALTER ROLE <user> PASSWORD` from the new `temper2-pg.pw` (over the container's unix socket), and ONLY after it succeeds advances the recorded generation to `keys.gen`'s. Until that step, temperd stays refused (not a silent bad password). The `keys.gen` line format `<state> <set> <gen>` is the contract the launcher reads and does not change. `check` reads no key file's content (I2): a file edited outside `place` is not seen.

5.4 The agent's memory split and a killed git (#567). None of these can be shown by a test without a real systemd and kernel. One drained host, `U='systemctl --user --machine=temper@.host'` in a root shell, `M=/home/temper/.temper/mirror/pragmaticalabs/pragmatica.git`, `G=$($U show temper-git.slice -p ControlGroup --value)`. The order is (e), (f), (a), (b), (c), (d), (g).
- (a) A real memory kill of git. `$U set-property --runtime temper-git.slice MemoryMax=8M`; then one pinned build of pragmatica (`temper build --host <host> ... --fresh`). Expected: `temper show <id>` = `LOST`, cause `start-failed`, the text says "ran out of its memory limit of 512 MiB" (it names the terms' figure, not the 8M set here), `rebooked_as` names a ticket on another host; `$U show temper-agent.service -p ExecMainStartTimestamp -p NRestarts` is the same as before. Red: the agent has a new start time; the ticket is `FAILED`; the text calls the commit or the bundle bad.
- (b) The clearing's stop, right after (a). `$U show temper-git.slice -p ActiveState -p TasksCurrent`; `find $M \( -name '*.lock' -o -name 'packed-refs.new' -o -name 'gc.pid' -o -name 'bundle-*.bundle' \)`. Expected: `ActiveState=inactive` with `TasksCurrent=0` or `TasksCurrent=[not set]`; `find` prints nothing. Red: `active`, a number above 0, or a file.
- (c) The next ticket. `$U set-property --runtime temper-git.slice MemoryMax=512M`; the same build again with `--fresh`. Expected: `PASSED`; `temper alarms` has no line of this host that says "mirror". Red: `start-failed` again, or a mirror alarm.
- (d) A real memory kill of the agent, no ticket on the host. `$U set-property --runtime temper-agent.service MemoryMax=64M`, wait for the restart, then `cat /home/temper/.temper/agent-last-stop` and `temper alarms`. Expected: `oom-kill`; `agent-oom-killed` for this host, gone after 5 minutes. Then `$U set-property --runtime temper-agent.service MemoryMax=1G` and a restart. Red: `signal` or an empty file (then systemd reports the kill by another word: `$U show temper-agent.service -p Result`, and `Restarts` reads the wrong one).
- (e) The install over the running agent. `agent-install --bundle agent-<TIP>.tar --sha256 <hex>` DRY, then `--live <TIP>`. Expected: `grep GIT_MAX /home/temper/.temper/agent-limits.env` = `TEMPER_AGENT_GIT_MAX=536870912`; `$U show temper-agent.service -p MemoryMax` = `1073741824`; `$U show temper-git.slice -p MemoryMax -p MemorySwapMax` = `536870912` and `0`; the agent link names `<TIP>`; the start time is after the install. Red: any old figure, or two starts.
- (f) What git and the agent use. In a second shell, during one pinned build of pragmatica whose commit the mirror does not have: `while sleep 0.1; do awk '$1=="anon"{print $2}' /sys/fs/cgroup$G/memory.stat; done | sort -n | tail -1`, and the same for the agent's own control group; at the end `cat /sys/fs/cgroup$G/memory.events`. Expected: git below 400 MiB (419430400), the agent below 700 MiB, `oom_kill 0`; a `max` above 0 is only page cache given back. Measured before, on cloudbb-20 (16 threads, git 2.43) in a slice of 512 MiB without swap: a clone 147 MiB, a full `fetch --refetch` 366 MiB, a checkout beside the detached `gc` 145 MiB, the `gc` 217 MiB, no kill. So 512 MiB stays. Red: `oom_kill` above 0, or git above 460 MiB.
- (g) The way back. `agent-install` with the previous release's tar, `--live <OLD>`. Expected: the unit, its drop-in, `agent-limits.env` and the link are those of `<OLD>`, `MemoryMax` of the agent is the old figure, `temper hosts` lists the host with a fresh poll, and a pinned build is `PASSED`. `temper-git.slice` and `agent-last-stop` stay behind; `<OLD>` reads neither. Red: the old agent does not start.
Never create a slice of your own at the top of the control groups on an agent host: the agent then reports `partition-drift` and takes no ticket.
Evidence: `EV/05-memory-split.txt`.

## 6. The installed CLI

6.1 Install `temper` (v2 CLI) under `~/.temper/cli/` of the operator account on the host (test install, full path used in every later command). GAP-4 (no CLI install step). Check `~/.temper/cli/<path>/temper --version`.
6.2 Verbs that exist on main: `wait show queue hosts alarms lane cancel build exec`; `log` refuses with a usage line. #550 adds `script`: `temper script <the build flags> -- <path in the repository> [args...]` runs that file of the commit under bash, and its exit code is the ticket's. There is NO `mutate` verb (GAP-6: a precondition PR, step 11). No `gate` verb is needed (GAP-7 RULED, step 12).

## 7. S0's C-checks (C-RUNBOOK-GAPS GAP-8, RULED)

S0's C-checks are the C rows of `stages/S0.md` (the Checks table, lines 88-110 of `~/IdeaProjects/oss/internal/temper-v2/stages/S0.md`). On the rehearsal host run every row that is not bigboy-, Mac- or read-only-specific: C1, C2, C3, C5, C6, C7, C8, C10, C15. Not run here: C11 (the Mac), C12 and C13 and C17 (read-only or bigboy), C16 (not in the ruling's list). C4 is adapted (below). `cloudbb-10` in the rows reads `cloudbb-r1`; `T` is uid `temper`. Roles: root steps (drop-ins, packages, `temper-docker`) are OWNER-ROOT, reads and uid-`temper` steps are TEMPER. Each row's own command is the check; each writes `EV/07-C<n>.txt` with command, exit and the read values, and records PASS / FINDING-FOR-THE-FAKE (a disagreement is a finding for the fake, not a pass; R-C preface). Red = the row's own red column; it stops the day at that step.

Order (guess [guess]; settle: the first row that contradicts it): C5's sampler first (it needs the day), C1, C8, C10, C15, C7, C6, C3, then C2 last because its (a) reboot arm restarts the host and C5's sampler is stopped before it (S0 C5 row); the kill-matrix reboot case (step 9, case 5) shares that reboot.

| Row | Step | Check (S0.md) | Pass condition | Red |
|---|---|---|---|---|
| C1 | 7.1 | precondition: `cgroup.controllers` of `user@<T>.service` lists `memory`; `command -v stress`. `systemd-run --user --unit=temper-job-c1 -p MemoryMax=256M -p RemainAfterExit=yes -p CollectMode=inactive -p RuntimeMaxSec=60` with `stress --vm-bytes 300M`; a 64M run; a `sleep 120` | 300M run reads `Result=oom-kill`; 64M run `exited(0)`; `sleep 120` reads `Result=timeout`, `ExecMainCode=killed` | any read is another `Result`/`ExecMainCode` pair than AD5's exit table |
| C2 | 7.7 | precondition: `loginctl show-user temper -p Linger` = `yes`; `--gate reboot` exits 0 before (a) and `--gate login-cap-oom` before (b); C5's sampler stopped. (a) `user@<T>.service.d/90-temper.conf` `Slice=temper.slice`; (b) `user.slice.d/90-temper.conf` `MemoryMax=L`, sessions of `aether` and root each allocating L/2+1 | (a) the manager sits at `/temper.slice/user@<T>.service` after restart and after a reboot with linger, `systemd-run --user` works; (b) one of the two is OOM-killed inside `user.slice`, the kernel `oom-kill` line names one of the two allocators' pids, a job unit in `temper.slice` meanwhile is untouched. The command after the check removes `user.slice.d/90-temper.conf` | manager not under `temper.slice`, or linger breaks; the cap applies per uid; a job dies; the victim is neither allocator (contaminated: re-run, never green). Needs the `aether` stand-in (step 14) or another login uid [guess; settle: CTO] |
| C3 | 7.6 | precondition: `/srv/temper/m2-seed` root-owned and `a-w` (`stat`). A pragmatica root build at `96f7df9ae661` with `MAVEN_ARGS="-Dmaven.repo.local=<ws>/.m2-local -Dmaven.repo.local.tail=/srv/temper/m2-seed"` | build passes and `git status` is clean | the build writes the tail, fails on the read-only seed, or dirties the tree. The seed is not made by any script in the tree [unverified: seed-host may make it, GAP-1] |
| C5 | 7.0 | precondition: sampler running at 10 s; `memory.stat` carries `file_dirty`, `file_writeback`, `slab_reclaimable`. Transient user unit `temper-c5-sampler` of the working uid, one TSV under `~/work/temper-c5/`, run over the day | the terms of AD1 as sampled pinned peaks (`pinned = memory.current - (active_file + inactive_file - file_dirty - file_writeback) - slab_reclaimable`), each term measured or marked `provisional=true` with `measured_in`. The unit is stopped before C2's `--gate reboot` read | a term neither measured nor marked provisional; `Q < Q_min` with every term final. A one-day host gives a sampler of less than the row's "at least one working day" only if started at step 7.0, so it starts first |
| C6 | 7.5 | precondition: `docker info` reads the systemd cgroup driver and `Firewall Backend: iptables`; no `daemon.json`; uid `temper` not in group `docker`; `--gate C6` exits 0 (and `--gate C6-g4` before (g4)). Owner command writes `temper-docker.service` (own `--data-root`, `--exec-root`, socket `/run/temper-docker.sock`, `--cgroup-parent=temper.slice`, `--bridge=temper0`, ...) and starts it; order (a), (b), (c), (e), (f), (g1)-(g3), (d)'s `temper-docker` arms, (g4)-(g6) | the row's arms (a)-(g6): containers land where stated, (d)'s system-daemon pair keeps connectivity, (e) uid `temper` is refused on the system socket and `temper-docker.sock` reads `root:temper-docker 660`, (g1)-(g4) print `/var/lib/temper-docker` (the content of `ops/v2/provision/docker-root`) | a container lands elsewhere than stated; the pair loses connectivity; (e) uid `temper` reaches the system daemon; (d)'s events read shows a create other than the recorded ids; (d)'s PostgreSQLContainer or Ryuk cannot start. The full text of the row is the check: read it from S0.md, do not paraphrase |
| C7 | 7.4 | precondition: the owner's command has installed `systemd-oomd` (255.4-1ubuntu8.18) with bigboy's `10-oomd-user-service-defaults.conf` and `10-oomd-root-slice-defaults.conf` drop-ins; `systemctl is-active systemd-oomd` = `active`; `/proc/pressure/memory` exists; `stress-ng` installed; `--gate C7` exits 0 before oomd is installed. The `oomd-dropins` row of 0.3 exists (refusal 83 without it) | control arm (`ManagedOOMMemoryPressure=kill` on `user@<T>.service`): an oomd kill in the journal, the killed unit reads `Result=oom-kill` with `memory.events` `oom_kill` delta 0; test arm (`=auto`; `=no` is not a systemd value and is ignored): no oomd kill while PSI `full avg10` stays >= 50%; `systemctl show user@<T>.service -p ManagedOOMMemoryPressure` reads `auto` with both `10-oomd` and `90-temper` present. The command after the check removes the package and drop-ins | the control gets no kill (change the load, not the claim); the control shows a kernel `oom_kill`; the test arm gets a kill; `10-oomd` wins over `90-temper` |
| C8 | 7.3 | precondition as C1. Start `temper-job-c8` (`exit 3` after 20 s), stop the would-be agent before 20 s, wait 60 s; a unit that exited 0 and then passed its `RuntimeMaxSec` | `systemctl --user show` gives `ExecMainCode=exited`, `ExecMainStatus=3`; the second unit reads `ExecMainCode=exited` with `Result=timeout` | the unit is unloaded, or `ExecMainStatus` is lost |
| C10 | 7.2 | precondition: `Delegate=yes` accepted by `systemd-run --user` (`cgroup.subtree_control` writable by uid temper) | the main process creates `driver/` and `m-1/`, moves itself and a child, sets `m-1/memory.max`, raises the child's `oom_score_adj`, reads `cpu.stat`, ends `m-1/` by `cgroup.kill` while `driver/` survives; an allocation past `m-1/memory.max` is killed inside `m-1/` (`memory.events.local` `oom` there), the driver lives | no writable sub-cgroup; `cgroup.kill` or the OOM kills the driver |
| C15 | 7.3b | precondition: `memory.oom.group` reads 0 in every cgroup under each root child (`find /sys/fs/cgroup -name memory.oom.group`); `--gate C15` exits 0. A test slice with `MemoryMax=2G` holds a process at adj 0 using 0.5 GiB and one at -800 using 1 GiB | pushing the slice past its limit kills the adj-0 process first; one `oom` event per kill (IK's one-victim premise) | the -800 process is killed first; `memory.oom.group` = 1 in any cgroup under any root child. (The row's "also on bigboy and cloudbb-9, read-only" part is not run here) |
| C4 (adapted) | 7.8 | the original (`stages/S3A.md:56`) reads `temperd` on bigboy's `127.0.0.1:8443` through a tunnel from cloudbb-10 and a restricted key that gives no shell. Adapted per C-RUNBOOK-GAPS: the check runs against the controller port on the SAME host (step 4's temperd) | `curl` of `127.0.0.1:<controller port>` on cloudbb-r1 reaches temperd; no tunnel unit exists, so the "tunnel unit reads active" and "restricted key gives no shell" halves are not run (the tunnel is tested at cutover step 6, step 4.4) | no route to temperd on the controller port. Port: [guess: from the temperd unit, GAP-5; settle: that unit] |

The `--gate <name>` preconditions are the `S0-gate` reads named in each row; where that reader is absent at `H` the row is `NOT RUN` naming it. The positive controls of S0 (the section after the table: "each check's red arm must go red once") are run for the rows above where cheap: C1 without `MemoryMax` reads `exited`; C8 with `RemainAfterExit=no` loses the unit; C10 writing `cgroup.kill` at the unit's root kills the driver; C15 with both adj values equal kills the larger process. Evidence `EV/07-C<n>.txt` plus the controls in `EV/07-controls.txt`.

## 8. FIRST ROW and the C-FAST-P3A row

8.1 FIRST ROW = step 0.2 (NoUnwiredSeams, no REQUIRED entry). It is repeated here only to be marked done: `EV/00-registers.txt` exists and is green. Red = the day does not reach this step.
8.2 C-FAST-P3A row, input 1 observed on the real host (TEMPER): a job.sh that traps TERM and exits 0 when `RuntimeMaxSec` fires. Run it as a transient user unit of uid `temper` with a short `RuntimeMaxSec`, for example `systemd-run --user --machine=temper@.host --unit=p3a -p RuntimeMaxSec=5 -p RemainAfterExit=yes /bin/sh -c 'trap "exit 0" TERM; sleep 60'` [guess: the exact flags; settle: the agent's own unit properties for job units, read from the agent source].
Read ONCE with `systemctl --user --machine=temper@.host show p3a -p ActiveState -p SubState -p Result -p ExecMainCode -p ExecMainStatus` after the timeout fired.
Expected (the claim under test): the unit is `deactivating` or `inactive`, or collected (`lost`), NEVER `ActiveState=active SubState=exited`. Then the agent's seal of that unit is not-PASS (the predicate reads ONE `systemctl show` and requires `active` + `exited` for PASS).
Red: `active`/`exited` observed. A red REOPENS P3 (C-FAST-P3A is then wrong; stop the day and tell the CTO).
Also record inputs 2-4 as far as the host allows without a uid-model row: 2 = same unit stopped by `systemctl --user stop`; 3 = unit gone after reboot (reboot arm: FS-9 is not run here, O-1205-FAST (a); record `not run`); 4 = a job killed by a signal (`ExecMainCode=killed`).
Evidence: `EV/08-p3a.txt`, with the raw `show` output.
8.3 No uid-model row runs here (not U5 P1-P8, FS-9, FS-11 off-host, FS-13). Jobs run as uid `temper`; the section 0 limit applies.

## 9. The kill matrix (C-RUNBOOK-GAPS GAP-9, RULED; level B)

IB correctness, not security (plan section 1). Expected outcomes come from the IK row (`design-v2-r13.md:323`; `design-v2-r9.md:283`): "A non-passing run reads `FAILED` only when every kill that could reach it in its window is explained by its own limit. A global kill, a queue-limit kill, a kill in the queue's standing dependencies, an oomd kill and a `temper-docker` restart read `LOST(<cause>)`. A passing run is never reclassified." (attribution over `/proc/vmstat oom_kill`, each limited cgroup's `memory.events`, `docker.service` and `containerd.service` restarts). Each case is run with a real ticket (step 10's `temper build` form) in flight, by OWNER-ROOT or TEMPER as the kill needs, then `temper wait ticket:<id>` and `temper show`.

| # | Kill | Command (who) | Records |
|---|---|---|---|
| 1 | the agent mid-job | `systemctl --user --machine=temper@.host kill temper-agent.service` (TEMPER) | ticket final state: FAILED or LOST(<cause>); whether the record is unchanged afterwards |
| 2 | temperd mid-accept | `systemctl kill temperd.service` while a ticket is being accepted (OWNER-ROOT) | same |
| 3 | the `temper2-pg` container mid-poll | `docker kill temper2-pg` while the agent polls (OWNER-ROOT) | same |
| 4 | the job's unit | `systemctl --user --machine=temper@.host kill <the job's temper-job-<id> unit>` (TEMPER) | same |
| 5 | reboot the host mid-job | `systemctl reboot` (OWNER-ROOT); linger restarts the agent | same, plus the agent is `active` again without a login |


PREDICTED causes (C-RUNBOOK-R2 (c); written before the day, from the IK row `design-v2-r9.md:283` and the code at `a6a1f9472`). Each is a `TicketCause` wire string (`v2/temper-protocol/.../verdict/TicketCause.java:13-25`), chosen by the first matching row of `CauseTable.java:35-44`. An observed cause that differs is a FINDING.

| # | Kill | Predicted final state, cause | Why (code path) |
|---|---|---|---|
| 1 | the agent mid-job | the run's own result; cause `none` if it passes (or its own `product`/`timeout`/`oom-own`), never LOST | the job runs in its own `temper-job-<id>` unit (`UnitArgv.java:162`, KillMode=control-group on that unit, not the agent's); the agent restarts (`temper-agent.service:29` Restart=always, RestartSec=5) and adopts the unit for an id listed in `running[]` on its own epoch (grant row, `design-v2-r9.md:279`) |
| 2 | temperd mid-accept | either no ticket (the CLI's submit fails with a mapped exit code, nothing stored) or a ticket that runs to its own result, cause `none`; never LOST, never two tickets | the accept is one transaction; a crash before commit stores nothing [guess: settle by reading the submit route's transaction boundary before the day]; temperd's restart depends on its unit (GAP-5, not yet written) |
| 3 | `temper2-pg` mid-poll | the run's own result, cause `none` once the database is back; while it is down `temper show` may answer 5xx and the agent's polls fail, and the job keeps running | the agent changes a unit only on a positive statement; a failed poll changes nothing (grant row). `docker kill` does not trigger the container's restart policy, so OWNER-ROOT runs `docker start temper2-pg` [guess: the container's restart policy is in GAP-5's definition] |
| 4 | the job's unit | `LOST`, cause `killed` | `systemctl kill` sends SIGTERM to the unit's control group; exit `Stopped` with no cancel request gives `Lost(SIGNAL)` (`VerdictRules.java:176-179`), which maps to `killed` (`CauseTable.java:103-105`) |
| 5 | reboot mid-job | `LOST`, cause `orphaned` | after boot, linger restarts the agent and the job's transient unit is gone: `NotLoaded` gives `Lost(UNIT_VANISHED)` (`ExitTable.java:80`), which maps to `orphaned` (`CauseTable.java:93-101`). A kernel OOM or a docker restart in the same window would match earlier rows (`oom`, `docker-restart`) and is a finding to explain |

Expected per IK (a case the row does not predict is a FINDING, never a pass): a kill the job's own limit does not explain types the ticket `LOST(<cause>)`; a ticket that had already passed stays ACCEPT; no case ends ACCEPT for a run whose evidence was cut off. The per-case causes are predicted in the table above.
Red: an outcome the IK row does not predict, or a record that differs after the case without a stated cause. The reboot case shares the host reboot with C2 (a) (step 7): run the two in one reboot only if the CTO accepts the combined read [guess]; otherwise two reboots.
Evidence `EV/09-killmatrix.txt` (one block per case: command, ticket id, final state, record before and after).

## 10. One build and the live acceptance (C-S5M-ACCEPT, s5-minimal:19)

10.1 Gate row before any cutover step. One real ticket, submitted with the installed CLI, never curl: `~/.temper/cli/<path>/temper build --mem <GiB> --deadline <min> <args>` (no `--mem` is exit 30 since #506; a build with no module selector and no `--tests`/`--its` that runs tests also needs `--full-reason "<what CI cannot run>"`) [guess: argv. settle: `SubmitVerbs.build` flags; `--sha` source is `temper build --sha <40 hex>` if that is the form the PR ships]. The ticket id is printed on stdout.
10.2 Wait to the verdict: `~/.temper/cli/<path>/temper wait ticket:<id>`; record `$?`. Expected: exit 0 on ACCEPT [guess: the exit-code table; settle: `WaitVerb` and C-S5M-WAIT] and the result file at the path the verb prints.
Quote in `EV/10-build.txt`: the full command, the exit code, the result file contents. Red: a wait that ends non-terminal (refused/unreadable), a verdict on a ticket whose findings are absent, or any exit other than the documented one.
10.3 The same ticket is the plan's per-host "one `temper build` waited to its verdict" (step 6 acceptance).

## 11. One mutate (C-RUNBOOK-GAPS GAP-6, RULED)

11.1 A CLI `mutate` verb is MISSING (`Cli.dispatch` knows wait, show, queue, hosts, alarms, lane, cancel, build, exec) and becomes a NEW prod-path item (level B): after cutover v1's `bb-mutate` is gone, so lanes need it. Precondition PR, listed in 0.3: it submits a mutate ticket that the #242 agent side runs (`temper-agent mutate <job.json>`; the exit table already holds control-red 16 and preflight-undecided 12). Work item: the lane that builds it (not yet named; CTO to name; [guess]).
11.2 Once the verb is on `H`: TEMPER runs one mutate through it, `~/.temper/cli/<path>/temper mutate --mem <GiB> --deadline <min> <args>` (no `--mem` is exit 30 since #506) [guess: argv; settle: the verb's usage line], then `temper wait ticket:<id>`; expected: exit 0, or one of the documented 16 (control-red) / 12 (preflight-undecided) with the verdict printed. Red: a mutate that never reaches the agent, or an exit outside the table. Evidence `EV/11-mutate.txt`.
11.3 If the verb is not on `H` the row is `NOT RUN (GAP-6)` and the day continues; the plan's "one mutate" is then carried to cutover step 6 by the CTO.

## 12. One gate run (C-RUNBOOK-GAPS GAP-7, RULED)

No `temper gate` verb is needed. Two parts.
12.1 (a) One real act through the broker, run by TEMPER: `/usr/local/lib/temper-v2/gate/temper-gate read-drift -- <argv of the row's act>` (row `read-drift`, `host-gates.rows:369`; its act is `gate /usr/local/lib/temper-v2/gate/lib/drift-read`, so the argv after `--` is that one command [guess: the exact token form; settle: `temper-gate --check read-drift`]). Expected: exit 0 with the row's output.
Then the refusals, 8 codes 80-87 (read from the `Refusal(...)` sites of `ops/v2/gate/temper-gate`): 80 no such row (`temper-gate nosuchrow -- x`); 81 argv matches no act of the row (`temper-gate read-drift -- /bin/true`); 82 a target uncapped (`memory.max max`); 83 an input unreadable, outside the layout, or not root-owned (the catch-all; for example the gate run from a copy outside `PREFIX/gate/`); 84 the caller is not uid 0 (the gate runs as the sudo target; run it without sudo); 85 the argv names not exactly one system unit; 86 a file or lib is a symlink / not root:root / writable; 87 the row has no gate act. Exit 64 is usage. The act that is expected to refuse with 81 is the one required refusal ("one argv outside the row is refused 8x"); the other seven are exercised where the host can produce them cheaply and recorded `NOT RUN` otherwise, each naming its code. Red: any act outside a row succeeds.
12.2 DROPPED (C-RUNBOOK-R2 (a)): v2 has no merge gate, so there is no merge-gate read. The gate run is 12.1 only: the broker act plus the one required 81 refusal ("one argv outside the row is refused 8x").
Evidence `EV/12-gate.txt` (the act, one block per refusal with its exit code).

## 13. Drift-read, the journal 5xx row, the root-only tests

13.1 drift-read green: `/usr/local/lib/temper-v2/gate/lib/drift-read` through the gate row `read-drift` (host-gates.rows:378) with the host's `/etc/temper/terms` `drift` keys. Expected: the read prints the drift report and the controller's `temper hosts` shows no drift alarm. Red: a drift alarm on a freshly provisioned host, or the Drift.read seam still PENDING (0.2). [guess: argv; settle: the row text]. Evidence `EV/13-drift.txt`.
13.2 Journal 5xx row (C-V210-ACCEPT): force one 5xx, for example the empty-read-after-insert path [guess: how to force it; settle: the temperd test that pins that path], then `journalctl -u temperd --since '-5 min'` must show the cause. Red: a 500 with no cause line. Evidence `EV/13-journal.txt`.
13.3 Root-only tests as real root: `RootIoTest#seam_asUidZero_isRefused` (cloudbb-9 has no user namespaces; fixlist-oplib-r1 item 8) and every other test skipped on the cloud builders for want of root. Run as root on THIS host, on a checkout of `H`, in the `v2/ops-tests` module, filtered: `mvn -pl v2/ops-tests -Dtest=RootIoTest test` [guess: the module path and goals; settle: `v2/ops-tests/pom.xml`; needs a JDK and Maven on the host: GAP-4]. Expected: the test runs (not skipped) and passes. Red: skipped, or red by assertion. Evidence `EV/13-root-tests.txt` with surefire's counts.

## 14. Rollback and its inverse once (OWNER-ROOT)

The cutover scripts are proven against fakes only (R-C). On a fresh host there is no v1, so the stand-ins are made AFTER v2 is provisioned (C-RUNBOOK-GAPS GAP-10, RULED: order solves it, no seam change).
Precondition, with its check (state it before step 14 starts): steps 3-5 are complete on this host (provisioner live run exit 0, ledger last line the provisioner's) BEFORE any `aether` exists. Check: `getent passwd aether` EMPTY at the start of 14.0, and `/etc/temper/ledger` last line is the provisioner's; red = `aether` exists before the provisioner ran (the provisioner refuses such a host) or the provisioner is re-run after the stand-ins (never done: the provisioner is not re-run after the stand-ins exist).
14.0 Stand-ins (OWNER-ROOT): create the account `aether` (with linger); as `aether`, the five v1 user units `kiln.service`, `temper-controller.service`, `bb-co-gc.timer`, `bb-co-gc-pressure.timer`, `temper-alarm.timer`, each a `sleep infinity` service or a no-op timer; and a docker container `temper-pg` (the second v1 container `kiln-pg` for the paused-container case, 14.6) [guess: images and unit text; settle: the CTO, GAP-10 names only the set]. The system `bb-jdk-update.timer` as a no-op system timer. Check: `systemctl --user --machine=aether@.host list-units` shows the five; `docker ps` shows both containers. These stand-ins are fixtures of this step only, not production files. Work item: a script for them if the CTO wants one (none in the tree).
14.1 Census, read only: `/usr/local/lib/temper-v2/cutover/v1-stop --census`. Expected: exit 0, lists units that run as aether (R-C F1, F9). Evidence `EV/14-census.txt`.
14.2 R-C pre-reads of the six units (A3 ActiveState, A5 ExecStart/WorkingDirectory, F9 alias, PATH `command -v systemctl docker ps id` all `/usr/bin/*`, linger text).
14.3 Dry: `v1-stop` (no flags). Expected: prints each act and the rollback line; no usermod/passwd/loginctl/crontab/atrm/pkill in the output; exit 0.
14.4 Live: `v1-stop --live <tip>`. Expected: exit 0 (exit 1 REFUSE changes nothing; exit 2 RED changed state, the rollback line was printed). Check: `systemctl --user --machine=aether@.host list-units` shows none of the five active; `docker ps` none of the two; `find ~aether -newer <record>` shows only the five enable links (R-C section 1). Record in `/var/lib/temper-cutover/v1-record` (root-only).
14.5 Inverse: `temper-rollback --live <tip>` (first its dry form). Expected: v2 units and containers stopped FIRST (the entries of `ops/v2/cutover/v2-units`, all `# unverified` today: the script warns; replace them with the names from steps 4 and 5), then every v1 unit and container restored; final check diffs the state against the record, any difference is exit 2; the record is archived `v1-record.rolled-back.<time>` plus a one-line tombstone; the Mac PATH line is printed from `ops/v2/cutover/v1-cli-path` (one line).
14.6 After rollback `systemctl list-units 'temper*'` shows nothing v2 active. Then run `v1-stop --live` again (allowed: no record) to prove the inverse is idempotent, and R-C "Paused container, rerun": with `kiln-pg` paused before v1-stop, interrupt rollback after r10 and rerun, record what docker answers to `docker start` on a paused container.
14.7 Honest limit recorded in the evidence: rollback restores v1 on bigboy only.
Evidence `EV/14-*.txt` (one per command). Red: any exit 2, any difference, or v2 still active.

## 15. Collect

15.1 CTO copies `EV/` into `~/IdeaProjects/oss/internal/temper-v2/rehearsal-<date>.md` as a one-page table: step, command, exit, verdict (PASS / RED / NOT RUN), commit of any fix. A `NOT RUN` row names its GAP.
15.2 Every [guess] hit or settled during the day is listed with its settling fact (for the next pin of the plan).

## 16. Findings

A finding is a disagreement between a fake and the host (R-C, R-P): fix the script or the fake, name the fix commit in `EV/`, re-run the step. A red of P3 (step 8.2) reopens P3.

## 17. Destroy the host (CTO, last)

`with-hcloud hcloud server delete cloudbb-r1` (GAP-3, RULED). Expected: `with-hcloud hcloud server list` no longer shows `cloudbb-r1`; the day's spend is within EUR 25 (record the figure in `EV/17-destroy.txt`). Red: the host survives, or the cap is exceeded.

## GAP list (10; 6 RULED, 1 withdrawn, 3 open; GAP-6 keeps one work item)

Rulings: C-RUNBOOK-GAPS (CTO, 2026-12-07, `round2-inputs.md:2399`).
1. GAP-1 OPEN (work item): no v2 `seed-host` script in the tree (S2's; `ops/seed-host.sh` was v1's, now only on branch v1-archive). The provisioner refuses a commit without `ops/v2/provision/seed-host`. Owner of the fix: S2's lane [unverified: lane name not read].
2. GAP-2: WITHDRAWN (lead): #228 (bc6999b99) ships FaultLog, which writes every 5xx cause and every open alarm to stderr.
3. GAP-3: RULED (C-RUNBOOK-GAPS): argv copied from `describe cloudbb-9`, image ubuntu-24.04, delete at step 17. Step 1.1.
4. GAP-4 OPEN (work item): no install step for the v2 artifacts (temperd, agent jar and `job.sh`, the CLI under `~/.temper/cli/`, `temper-terms`, `temper-gate`, the `/usr/local/lib/temper-v2/` layout, a JDK and Maven for step 13.3). Not in C-RUNBOOK-GAPS; the lead reads packaging separately (INSTALL item).
5. GAP-5 OPEN (work item): no unit, script or compose file for temperd and its `temper2-pg` container and volume (image, port, credentials, agent keys, env). Not in C-RUNBOOK-GAPS.
6. GAP-6: RULED as a NEW prod-path item (level B): the CLI `mutate` verb; precondition PR in 0.3, work item OPEN until it lands (lane not yet named). Step 11.
7. GAP-7: RULED (C-RUNBOOK-GAPS, amended by C-RUNBOOK-R2 (a)): one broker act plus the 81 refusal; the merge-gate part (b) is DROPPED, as v2 has no merge gate. Step 12.
8. GAP-8: RULED: S0.md C rows C1-3, 5-8, 10, 15, C4 adapted to the controller port on the same host. Step 7.
9. GAP-9: RULED: the five kill cases against the IK row. Step 9.
10. GAP-10: RULED: provision v2 first, then the stand-ins, then rollback and its inverse. Step 14.
