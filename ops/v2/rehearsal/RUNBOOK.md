# v2 rehearsal runbook (bigbang-plan section 3 step 0; C-PROD-PATH, 2026-12-07)

One day, one fresh cloud host, v2 end to end. Written from main a6a1f9472 and the plan; every command below was read from a script header or the code,
never invented. Where a script or flag does not exist the line says `GAP-n` (the list is at the end). Every other unknown is a `[guess]` with what settles it.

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
- seed-host (S2's script; `ops/v2/provision/seed-host`, executable; the provisioner refuses a commit without it, R-P 17). GAP-1.
- oomd-dropins (`ops/v2/provision/oomd-dropins`; leaves the row `oomd-dropins`; the C7 acts refuse 83 without it).
- Drift.read wiring (the REQUIRED seam; with SourceWorkspace.fromSha and SourceGate.run, folded into #213 per C-REHEARSAL-GAP-LANES).
- LOGLANE (C-LOGLANE-V4: `log` and `lane --close`; today `temper log` answers usage "the controller serves no log route yet").
- The `<state>/out/` required-host row (F7) and the out/<id> collection (F4), the one follow-up PR of C-V213 round 2.
- The pre-rehearsal gate C-V210-ACCEPT: temperd logs every 5xx cause and every alarm raised to stderr: DONE by #228 (bc6999b99, `v2/temperd/src/main/java/org/pragmatica/temper/v2/temperd/fault/FaultLog.java`); the rehearsal's journal row checks it (lead correction of GAP-2).
- The source-bundle WP (C-S5M-VERBS: `temper build` submits a bundle, never curl) and #214's routed verbs.
Red = any of these not on `H`.
0.4 Cost guard. EUR 25/day cap; the host is created and destroyed by CTO through `with-hcloud` only (no token in the shell; never re-export it).

## 1. The host

1.1 Create. CTO: `with-hcloud <create command>` for ONE fresh Debian host named `cloudbb-r1` [guess: the name; settle: CTO]. The exact `hcloud server create` argv (type, image, location, ssh key) is the CTO's recorded fleet recipe. GAP-3: no rehearsal-host create script exists in the tree; the CTO names the argv in `EV/01-host.txt`.
Expected: the host answers `ssh`; `cat /etc/os-release` is Debian. Red: unreachable, or not fresh (`getent passwd aether` succeeds: the provisioner refuses such a host).
1.2 Record the start time and the day's running cost estimate in `EV/01-host.txt` (the cap is checked again at 1.3 and at the end).
1.3 Cleanup is step 17 and is not optional: a host alive after the day is a red of the rehearsal.

## 2. Install the repo's v2 files on the host

2.1 GAP-4: there is no install step for the v2 artifacts (temperd, the agent jar and `job.sh`, the CLI, `temper-terms`, `temper-gate`, the cutover scripts, the `/usr/local/lib/temper-v2/` layout with root-owned chain). The lead reads packaging separately; this runbook starts at "files are at `/usr/local/lib/temper-v2/` and the jars at the paths the units name". Until then each step below names the repo path it expects the file to come from.
2.2 Trust check (R-C Trust): `namei -l /usr/local/lib/temper-v2/cutover/v1-stop` shows root-owned, not group/other-writable along the chain. Red: any other owner.

## 3. Provisioner and seed-host (OWNER-ROOT)

3.1 R-P items 1-8, 10-14, 18 are answered on this host BEFORE the live run (each is a place a fake stood in for a tool); record each answer in `EV/03-provision-checks.txt`.
3.2 Dry run: `/usr/local/lib/temper-v2/provision/temper-provision --src <git checkout of temper> --tip <H, 40 hex> --host cloudbb-r1 --q0 <size> --digest <64 hex> --login-key <pubkey file>` (no `--live`).
Expected: every step prints SKIP, DO or REFUSE and its inverse; exit 0; nothing written. Red: exit 3 (REFUSE) or 2 (usage). `SUDO_USER` must name the owner's login user (not root, not temper).
`--q0` value: [guess: the owner's figure; settle: owner, argument never computed from the host (C-S0-CODE 3)]. `--digest`: [guess: the pinned fixture image digest; settle: the rows' `<D>` pin].
3.3 Live: the same argv plus `--live`. Order inside the run: provisioner steps, seed-host, the provisioner's ledger line LAST (R-P 16, 17). Expected: exit 0; `/etc/temper/provisioned` holds `temper <uid>` and `tpc <uid>` (R-P 11); `/etc/temper/admins` is root-only 0600 and empty (R-P 14); ledger last line is `<UTC> provision <md5 rows> <md5 terms> <md5 rows-at-tip> <H>`. Red: exit 3 or 4; a second `--live` run changes anything (rerun it once and diff).
3.4 R-P 9, 15-17 are read after the live run (seed-host's ledger line is line 1 and the provisioner's line 2 on a fresh host [guess; settle: the host]).
3.5 Seed-host's own invocation and argv: GAP-1 (no script in the tree; `ops/seed-host.sh` on main is v1's, not v2's [unverified: not read in full]).
Evidence: `EV/03-provision-dry.txt`, `EV/03-provision-live.txt`, `EV/03-ledger.txt` (`cat /etc/temper/ledger` [guess: path; settle: C-BB2-LEDGER-PATH]).

## 4. Controller with its own temper-pg (OWNER-ROOT, then CTO)

4.1 A NEW postgres container and volume for the controller DB, named `temper2-pg` [guess: the name, plan section 3 step 3]. On this fresh host there is no v1, so the name only has to differ from `temper-pg` for the rollback test in step 14. GAP-5: no script, unit or compose file creates it; the DB image, port, password handling and the temperd unit (`temperd.service`, its env: DB URL, agent keys, listen address) are not in the tree.
4.2 Start temperd. GAP-4 and GAP-5 (no `temperd` main-class launcher or unit in `ops/v2`; `v2/temperd` has no `main`).
4.3 Check: `curl` of the read route the CLI uses, or `temper hosts` with the installed CLI (step 6) answers; the migrations apply once (a restart applies none). [guess: route names; settle: `v2/temperd/.../fleet`] Red: temperd exits, or answers 5xx with no `journalctl -u temperd` line (the C-V210-ACCEPT gate).
Evidence: `EV/04-controller.txt` (`systemctl status temperd`, `journalctl -u temperd -n 50`, `docker ps`).
4.4 The controller runs on the rehearsal host itself [guess: bigboy is still on v1; settle: the CTO wants the tunnel tested too, which needs a second fresh host and doubles the cost]. The tunnel is not rehearsed (C-BB-PLAN 5.2: it is tested at cutover step 6).

## 5. The agent (OWNER-ROOT installs, TEMPER runs)

5.1 Unit: `ops/v2/agent/temper-agent.service`, a user unit of uid `temper` under `temper.slice`. Files the unit names (all written by the installer, none by hand): `~temper/.temper/agent.env` (0600: key and controller address), `~temper/.temper/agent-limits.env` (`TEMPER_AGENT_XMX=<temper-terms derive agent xmx>`), `~temper/.config/systemd/user/temper-agent.service.d/10-limits.conf` (`MemoryMax=<derive agent memory_max>`), `~temper/.temper/agent/job.sh`. GAP-4: the installer that writes them does not exist.
5.2 Start: `systemctl --user --machine=temper@.host enable --now temper-agent.service`. Expected: `ActiveState=active`; the controller lists the host (`temper hosts`); the ExecStartPre refusal fires when the drop-in is removed (try once: remove, start, expect refusal, restore). Red: starts without MemoryMax.
Evidence: `EV/05-agent.txt`.

## 6. The installed CLI

6.1 Install `temper` (v2 CLI) under `~/.temper/cli/` of the operator account on the host (test install, full path used in every later command). GAP-4 (no CLI install step). Check `~/.temper/cli/<path>/temper --version`.
6.2 Verbs that exist on main: `wait show queue hosts alarms lane cancel build exec`; `log` refuses with a usage line. There is NO `mutate` verb and NO `gate` verb (GAP-6 and GAP-7), see steps 11 and 12.

## 7. S0's C-checks

7.1 The plan names them ("S0's C-checks") without a list in the files read. GAP-8: the list and the commands of the C-checks are not in the cutover scripts' headers or in `ops/v2`. Until the CTO names them, the C-checks run are the R-P items not already taken in step 3 (R-P 1-18 in full) and the R-C "Real-host behaviours" bullets. Record each as PASS / FINDING-FOR-THE-FAKE in `EV/07-checks.txt`. A check that disagrees is a finding for the fake, not a pass (R-C preface).

## 8. FIRST ROW and the C-FAST-P3A row

8.1 FIRST ROW = step 0.2 (NoUnwiredSeams, no REQUIRED entry). It is repeated here only to be marked done: `EV/00-registers.txt` exists and is green. Red = the day does not reach this step.
8.2 C-FAST-P3A row, input 1 observed on the real host (TEMPER): a job.sh that traps TERM and exits 0 when `RuntimeMaxSec` fires. Run it as a transient user unit of uid `temper` with a short `RuntimeMaxSec`, for example `systemd-run --user --machine=temper@.host --unit=p3a -p RuntimeMaxSec=5 -p RemainAfterExit=yes /bin/sh -c 'trap "exit 0" TERM; sleep 60'` [guess: the exact flags; settle: the agent's own unit properties for job units, read from the agent source].
Read ONCE with `systemctl --user --machine=temper@.host show p3a -p ActiveState -p SubState -p Result -p ExecMainCode -p ExecMainStatus` after the timeout fired.
Expected (the claim under test): the unit is `deactivating` or `inactive`, or collected (`lost`), NEVER `ActiveState=active SubState=exited`. Then the agent's seal of that unit is not-PASS (the predicate reads ONE `systemctl show` and requires `active` + `exited` for PASS).
Red: `active`/`exited` observed. A red REOPENS P3 (C-FAST-P3A is then wrong; stop the day and tell the CTO).
Also record inputs 2-4 as far as the host allows without a uid-model row: 2 = same unit stopped by `systemctl --user stop`; 3 = unit gone after reboot (reboot arm: FS-9 is not run here, O-1205-FAST (a); record `not run`); 4 = a job killed by a signal (`ExecMainCode=killed`).
Evidence: `EV/08-p3a.txt`, with the raw `show` output.
8.3 No uid-model row runs here (not U5 P1-P8, FS-9, FS-11 off-host, FS-13). Jobs run as uid `temper`; the section 0 limit applies.

## 9. The kill matrix

9.1 Level B, IB correctness not security (plan section 1). GAP-9: no kill-matrix script, test or row list exists on main (a search of `ops/` and `v2/` for it finds none). The CTO names the cases (kill the agent mid-job, kill temperd mid-accept, kill the DB container, kill the job's unit) or the step is recorded `not run`. Each case's expected outcome: the next poll or read says so (no verdict is invented), and the ticket ends LOST or is re-run, never ACCEPT.
Evidence: `EV/09-killmatrix.txt`.

## 10. One build and the live acceptance (C-S5M-ACCEPT, s5-minimal:19)

10.1 Gate row before any cutover step. One real ticket, submitted with the installed CLI, never curl: `~/.temper/cli/<path>/temper build <args>` [guess: argv. settle: `SubmitVerbs.build` flags; `--sha` source is `temper build --sha <40 hex>` if that is the form the PR ships]. The ticket id is printed on stdout.
10.2 Wait to the verdict: `~/.temper/cli/<path>/temper wait ticket:<id>`; record `$?`. Expected: exit 0 on ACCEPT [guess: the exit-code table; settle: `WaitVerb` and C-S5M-WAIT] and the result file at the path the verb prints.
Quote in `EV/10-build.txt`: the full command, the exit code, the result file contents. Red: a wait that ends non-terminal (refused/unreadable), a verdict on a ticket whose findings are absent, or any exit other than the documented one.
10.3 The same ticket is the plan's per-host "one `temper build` waited to its verdict" (step 6 acceptance).

## 11. One mutate

11.1 GAP-6: the CLI has no `mutate` verb (`Cli.dispatch` knows wait, show, queue, hosts, alarms, lane, cancel, build, exec; plan 1927: the mutate rows are REQUIRED-LATER and make S6 WP3 a cutover-critical item). The rehearsal runs one mutate once S6 WP3 ships its entry point; the command is then `<mutate entry> <args>` [guess]. Evidence `EV/11-mutate.txt`; if absent at the rehearsal head this row is `not run` and the plan's "one mutate" is carried to cutover step 6, which the CTO decides.

## 12. One gate run

12.1 The gate (`/usr/local/lib/temper-v2/gate/temper-gate <row> -- <argv...>`, run by TEMPER; refuses with exit 80-87 or 64) is exercised by one real act, for example `temper-gate read-drift -- ` [guess: row id and argv; settle: `ops/v2/gate/rows/host-gates.rows`]. GAP-7: there is no `temper gate` verb; the plan's "gate run" at acceptance also needs "one PR with temper ACCEPT and a red CI is refused", which is a cutover row and needs a real PR, not this host.
Expected: exit 0 with the row's output, a refusal (80-87) for an argv the row does not allow. Red: any act outside a row succeeds. Evidence `EV/12-gate.txt`.

## 13. Drift-read, the journal 5xx row, the root-only tests

13.1 drift-read green: `/usr/local/lib/temper-v2/gate/lib/drift-read` through the gate row `read-drift` (host-gates.rows:378) with the host's `/etc/temper/terms` `drift` keys. Expected: the read prints the drift report and the controller's `temper hosts` shows no drift alarm. Red: a drift alarm on a freshly provisioned host, or the Drift.read seam still PENDING (0.2). [guess: argv; settle: the row text]. Evidence `EV/13-drift.txt`.
13.2 Journal 5xx row (C-V210-ACCEPT): force one 5xx, for example the empty-read-after-insert path [guess: how to force it; settle: the temperd test that pins that path], then `journalctl -u temperd --since '-5 min'` must show the cause. Red: a 500 with no cause line. Evidence `EV/13-journal.txt`.
13.3 Root-only tests as real root: `RootIoTest#seam_asUidZero_isRefused` (cloudbb-9 has no user namespaces; fixlist-oplib-r1 item 8) and every other test skipped on the cloud builders for want of root. Run as root on THIS host, on a checkout of `H`, in the `v2/ops-tests` module, filtered: `mvn -pl v2/ops-tests -Dtest=RootIoTest test` [guess: the module path and goals; settle: `v2/ops-tests/pom.xml`; needs a JDK and Maven on the host: GAP-4]. Expected: the test runs (not skipped) and passes. Red: skipped, or red by assertion. Evidence `EV/13-root-tests.txt` with surefire's counts.

## 14. Rollback and its inverse once (OWNER-ROOT)

The cutover scripts are proven against fakes only (R-C). On a fresh host there is no v1, so the v1 units and containers do not exist: seed them first. GAP-10: no script creates stand-in v1 units (`kiln.service`, `temper-controller.service`, `bb-co-gc.timer`, `bb-co-gc-pressure.timer`, `temper-alarm.timer` as aether user units; system `bb-jdk-update.timer`; containers `kiln-pg`, `temper-pg`). Also `aether` must exist for the user units, which contradicts the provisioner's "no aether" refusal on a fresh host [guess: create `aether` AFTER step 3 by hand for this step only; settle: the CTO].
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

`with-hcloud <delete command>` for `cloudbb-r1` [guess: argv; same recipe as 1.1]. Expected: the host is gone from the project's server list; the day's spend is within EUR 25 (record the figure in `EV/17-destroy.txt`). Red: the host survives, or the cap is exceeded.

## GAP list (10)

1. GAP-1: no v2 `seed-host` script in the tree (S2's; `ops/seed-host.sh` is v1's). The provisioner refuses a commit without `ops/v2/provision/seed-host`.
2. GAP-2: WITHDRAWN (lead): #228 (bc6999b99) ships FaultLog, which writes every 5xx cause and every open alarm to stderr.
3. GAP-3: no script or argv recorded for creating and deleting the rehearsal host (the CTO's `with-hcloud` recipe).
4. GAP-4: no install step for the v2 artifacts (temperd, agent jar and `job.sh`, the CLI under `~/.temper/cli/`, `temper-terms`, `temper-gate`, the `/usr/local/lib/temper-v2/` layout, a JDK and Maven for step 13.3); the lead reads packaging separately.
5. GAP-5: no unit, script or compose file for temperd and its `temper2-pg` container and volume (image, port, credentials, agent keys, env).
6. GAP-6: no `mutate` verb in the CLI. The agent side is merged (#242, 64bac1182: S6 WP3 mutate driver); how a lane submits a mutate ticket is unread [settle: CTO / #242's PR body].
7. GAP-7: no `temper gate` verb; the gate is only `temper-gate <row> -- <argv>` as the broker, and the "PR with ACCEPT and red CI is refused" row needs a real PR.
8. GAP-8: S0's C-checks are not listed in any file read.
9. GAP-9: no kill-matrix definition (cases, script or test) on main.
10. GAP-10: no stand-in v1 setup for step 14 on a host that never had v1, and `aether` conflicts with the provisioner's refusal.
