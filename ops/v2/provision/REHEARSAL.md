# temper-provision: rehearsal-host checks (B5 r1)

The fake root and fake tools in `v2/ops-tests` cannot show these. Run each on a REBUILT Debian rehearsal host (a disposable cloud host, never a live one),
record the answer in the hand-off, and fix the script or the fake where they differ. Nothing here is guessed in the script without a test; each line is a
place where a fake stands in for a host tool.

1. dpkg-query: `dpkg-query --show -f '${db:Status-Abbrev}\n' uidmap slirp4netns passt` prints `ii ` per installed package (note the trailing space: the
   script splits on whitespace), and for a package dpkg has never seen prints nothing on stdout, a message on stderr, rc 1. Also check a
   `rc`-state package (`rc `, config files only): the script treats it as not installed.
2. apt-get: `apt-get install -y uidmap slirp4netns passt` resolves all three on the target Debian release (`passt` is not in every release).
3. useradd: `useradd --create-home --shell /bin/bash --comment ... --password '!' temper` on a Debian whose /etc/login.defs sets SUB_UID_COUNT may add a
   subuid/subgid line by itself. Read /etc/subuid and /etc/subgid right after the useradd: if a `temper:` range is already there, `subid_present`
   is true, usermod is skipped, and the range is useradd's, not ours (the free-range choice is not used). Settle which range the host ends with.
4. usermod: `usermod --add-subuids A-B --add-subgids A-B temper` writes `temper:A:count` lines (the range text is first-last, the file is first:count);
   check the count the file shows is 65536, and whether this usermod refuses or silently allows a range that overlaps another user's.
5. getent: passwd absent is rc 2; a bad database name is rc 1; an NSS backend that is down answers rc 2 or 3 (the script reads only rc 0 and rc 2
   without a fail: confirm what an unreachable backend returns here). `getent shadow temper` as root returns the `!` locked field.
6. useradd on an existing /home/temper (a re-image that kept the home): record the exit code and message. The script does NOT check for the directory (it has no
   such refusal): a useradd that fails is a FAIL (rc 4) after the steps before it, and one that only warns leaves the old home as it was. Settle which one this Debian does.
7. visudo: `visudo --check --file /run/temper-provision/temper-gate` (the check copy, root-owned dir 0700) accepts the one line and rejects a malformed one; after the final write `visudo --check` on the whole configuration passes, and a failure there is reported naming /etc/sudoers.d/temper-gate.
8. loginctl enable-linger temper creates /var/lib/systemd/linger/temper.
9. seed-host (S2, another lane): (a) the ledger line it appends has the word `seed-host` as its SECOND field (the provisioner's done-marker; a guess until
   S2 lands), (b) it rewrites `<A>` in /etc/temper/host-gates.rows (the script accepts any non-space token at each `<A>`, nothing else), (c) it
   writes /etc/systemd/system/temper.slice with MemoryMax and `Delegate=yes` (and the user-<T>.slice cap), and the provisioner never does.
10. root-io owner rule: a component owned by another uid (/etc/temper owned by uid 1001) is refused by root-io's walk (rc 12) before any write.
11. The provisioner record /etc/temper/provisioned (root, 0644) holds `temper <uid>` and `tpc <uid>` after a fresh run, and a second run leaves it unchanged.
12. sshd (C-B5-KEYS-MODE 1, C-V247-R1 2): `sshd -t` passes with /etc/ssh/sshd_config.d/90-temper-login.conf in place; `sshd -T -C user=temper,host=x,addr=127.0.0.1` prints
    `authorizedkeysfile /etc/ssh/authorized_keys/temper`; `sshd -T -C user=root,host=x,addr=127.0.0.1` (and the same for the owner's login user, taken from SUDO_USER) prints
    the same lines with and without the drop-in (the script compares them byte for byte; a Match that leaks out of the Include is a FAIL). When any of the three checks fails the
    drop-in is removed again (it was absent before), every sshd file is as it was, nothing is reloaded and the key file is not written. After `systemctl reload ssh` a login
    as temper with the provisioned key succeeds and a key line placed in ~temper/.ssh/authorized_keys is NOT honoured. A host whose sshd_config has no
    `Include /etc/ssh/sshd_config.d/*.conf` line is refused (never edited).
13. mirror (C-B5-GAPS2 Q1b): `setpriv --reuid=temper --regid=temper --init-groups /usr/bin/git clone --mirror https://github.com/<repo>.git` works with the fixed
    environment on the host (setpriv present, HOME=~temper), the result is owned by temper, and a rerun prints `plan mirror SKIP`. A path that exists and is not a
    bare repository is refused and left as it is.
14. admins: /etc/temper/admins is root-only (0600) and empty on a cloud host.
15. `--tip` names a commit present in `--src`; a working-tree edit of `--src` changes nothing that is installed (root-io reads git objects only).
16. terms and the ledger (C-B5-LEDGER-VALUES-R, C-V247-R1 1): `--host NAME` names a file `ops/v2/provision/terms/NAME.toml` at `--tip`; it is installed as /etc/temper/terms (0644) and read back through
    root-io, which must give the blob's bytes. A commit without the file is refused `terms-absent` before any write (the register row `terms` in
    gate/rows/required-host.tsv holds the rehearsal until each cutover host's file is committed). The ledger line is `<UTC> provision <md5 rows> <md5 terms> <md5 of the unsubstituted
    rows at --tip> <tip>`; the two md5s are of the installed files READ BACK through root-io at the ledger step, never computed from the source. The ledger step is the LAST step
    of the run, after seed-host (C-V247-R1 addendum a): seed-host may rewrite `<A>` in the rows in the same run, the gate reads the ledger's LAST line, and the provisioner's line
    describes what seed-host left. On a fresh host seed-host's own line is therefore line 1 and the provisioner's line 2 (guess: the real seed-host appends to an absent ledger; settle on
    the host). It appends iff this run wrote a host byte (slices and seed-host included) or the ledger's last line is not a provision line that matches the read-back (a run stopped
    before its append). It refuses only when the installed bytes are not what the tip installs (a Failed after the write, nothing appended); a ledger-append that
    fails fails the run (rc 4). `SUDO_USER` must name the owner's login user (not root, not temper), else the run is refused before any read or write: the sshd check compares root's and
    that user's settings with and without the drop-in.
17. seed-host (item 5 of C-V247-R1): there is no ops/v2/provision/seed-host in the tree yet (S2's); the provisioner REFUSES a commit without an executable one and runs it before the ledger
    step, so the order of a rebuilt host is: provisioner steps, seed-host, the provisioner's ledger line (last).
18. fs.protected_hardlinks (C-V245-G2): on each host `sysctl fs.protected_hardlinks` prints `fs.protected_hardlinks = 1`; record the value. Reason: /etc/temper inputs are read by a leaf-only reader, which is safe only because uid temper cannot hardlink a root-owned file there.
19. mirrors exist (C-PROD-PATH): the provisioner creates the mirrors (`act_mirror`, from provision/mirrors.txt), so the register no longer holds a `mirror` row. After a run, each line `<owner>/<name>` of ops/v2/provision/mirrors.txt names a directory `~temper/.temper/mirror/<owner>/<name>.git` (the state directory's mirror/), and `stat -c '%U %G' ~temper/.temper/mirror/<owner>/<name>.git` prints `temper temper`. Check every line, e.g. `while read -r r; do stat -c '%n %U %G' ~temper/.temper/mirror/$r.git; done < ops/v2/provision/mirrors.txt` (add `--` and skip blank or `#` lines if the file gains them); a missing path or another owner is a defect of the provisioner, not of the host.
20. bigboy (C-INSTALL-PLAN G2, C-SH-PLAN 17): the provisioner no longer refuses a host because uid `aether` exists; its one gate is drift-read's `s3` mode (the AETHER class: no OTHER identity holds privilege over temper). On bigboy, where aether exists: (a) `getent passwd aether` succeeds and `getent group temper` lists no member besides temper itself (a second member there is the S3 refusal, rc 3 naming drift-read s3), (b) a dry run `temper-provision ... ` (no `--live`) prints `preflight ok: S3 holds ...` and no REFUSE row, (c) `drift-read s3` run by hand from the same commit's source (`python3 -IS - s3 < ops/v2/gate/lib/drift-read`, as root) exits 0 and prints `drift-read s3: green`. Record the output of (c) and, if it exits 82 or 83, which finding it names: that is the host to fix before provisioning, not a defect of the script. Admins precondition (C-V276-R1 2, amended): the invoking owner (SUDO_USER, `aether` on bigboy) IS the admin. S3 judges the EFFECTIVE admin set: the names in `/etc/temper/admins`, or SUDO_USER (plus explicit `--admin NAME` flags, never inferred) when the file is absent or empty; the provisioner passes it to `drift-read s3` (DRIFT_ADMINS) and a dry run and a live run give the same answer. Nothing is written before the decision: a `--live` run writes exactly that set into `/etc/temper/admins` (root:root 0600) in its act phase. S3 admits that set, root and temper; any other sudoer, group member or writer of a temper path is the S3 refusal. The skip of the seed-host step on a rerun reads the LAST seed-host ledger line's terms md5 (field 4) against the installed terms: after a changed `--q0` in the terms, a rerun must call seed-host again (its ledger line carries the new md5), and so must a rerun with another stage set (`--through` value, `--move`): `/etc/temper/seed-stage` records the set of the last apply.
