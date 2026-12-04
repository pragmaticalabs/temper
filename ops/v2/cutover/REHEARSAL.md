# Rehearsal-host checks for the cutover scripts (fixlist B6 item 10)

The scripts are proven against fakes only (`test/fake-tool`, written from man pages: [unverified] against a real host). Before bigboy,
run v1-stop (DRY, then --live) and temper-rollback on the rehearsal host (plan section 3 step 0) and confirm each line below.
A check that disagrees is a finding for the fake, not a pass.

## Real-host divergences D3-D6 (L2)
- D3 user manager: `systemctl --user --machine=aether@.host show|list-*` reaches aether's manager (reads only; no act goes there).
  After `loginctl enable-linger` the manager comes up with latency (the read retries 5 x CUTOVER_WAIT); after `disable-linger` it stops
  and takes its units down. `loginctl list-sessions --no-legend` columns are SESSION UID USER ...; `user@<uid>.service` is the manager.
- D4 gpasswd: `-d` on a non-member exits non-zero (v1-stop only drops recorded groups); `-a` is idempotent and does not validate other
  members, so a stale name in /etc/group no longer breaks the rollback (it never rewrites a list). Confirm both.
- D5 `passwd -S` field 2 is L / P / NP on this distro (the lock branches of the rollback assume it); confirm `usermod -L/-U` and `passwd -d`.
- D6 docker: `docker inspect -f '{{.State.Status}}|{{.HostConfig.RestartPolicy.Name}}|{{.HostConfig.RestartPolicy.MaximumRetryCount}}'`
  prints these three fields (policy name may be empty for "no"); `docker update --restart=on-failure:5` keeps the count;
  `docker stop` stops a restarting and a paused container; `docker pause` after `docker start` restores a paused one.

## Added by S1 / S2 (what the fakes assume about the real tools)
- `usermod -e YYYY-MM-DD` sets expiry (field 8 of /etc/shadow, days since epoch); `usermod -e ""` removes it. Round trip of a prior
  expiry must be exact. `days_to_date` uses GNU `date -u -d @N`.
- With `UsePAM yes` the pam_unix account check refuses the expired account for a key login (the lock alone does not, L1 F1). Try a real
  `ssh -i <aether key>` before and after step 2, and `ssh -N -L` (a forward needs a login: it must fail too).
- `sshd -T -C user=aether,host=localhost,addr=127.0.0.1` prints lower-case `usepam`, `denyusers`, `allowusers`; PAM `@include common-account`
  and `account include|substack` are followed (the first pam_unix/pam_permit/pam_deny account line decides: honest limit, not a full PAM run).
- `atq` as root lists every user's jobs with the user as the LAST column; an aether job must make v1-stop REFUSE.
- `systemctl show -p User -p Triggers` of a real unit prints the resolved User= (drop-ins merged) and, for a timer, `Triggers=<service>`;
  `user@<uid>.service` has `User=` the uid and is exempt from the census (S1's final check requires it inactive).
- The user manager's own units (dbus.socket, systemd-tmpfiles-clean.timer, ...) are "every unit of aether's manager": expect the census
  to list them. Each must then be named in v1-units (`user <name>`; v1-stop never acts on them). Confirm the list is bounded.
- sudoers / polkit: no real rule may name aether as a Runas / grant it (the final check is RED otherwise).
- `find -perm /077` (record trust, GNU find) behaves as on the fake root.

## Seams the cutover tests use that production does not have (to replace by the root-io seam in phase 2)
- Tests run unprivileged in /tmp, so the owner (root) of the record, scripts, lib and lists is NOT checked yet; only group/other write bits
  are. On the rehearsal host confirm root ownership of the whole chain by hand until root-io lands: `namei -l <script path>`.

## Honest limits (root trusted, not covered)
- Root starting aether's user manager or a session after the check: root is trusted.
- sshd Match blocks beyond `-C`, HostbasedAuthentication, GSSAPI, pam_access/pam_succeed_if, at.allow/deny, cron.allow/deny.
- A unit enabled both persistently and in /run is recorded `enabled`: the rollback restores the persistent link only.
