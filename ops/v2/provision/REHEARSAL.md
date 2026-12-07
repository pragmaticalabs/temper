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
   writes /etc/systemd/system/temper.slice with MemoryMax and `Delegate=yes`, and the provisioner never does.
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
20. oomd-dropins (C-V2-LAYOUT-B item 3, C-OOMD-PLAN; the program is `provision/oomd-dropins on|off`, installed with the ops/v2 tree at /usr/local/lib/temper-v2/provision/oomd-dropins, root-owned, `namei -l` clean). It writes three files and starts or stops `systemd-oomd`, nothing else:
    - `/etc/systemd/system/user@.service.d/10-oomd-user-service-defaults.conf` (ManagedOOMMemoryPressure=kill, Limit 50%), `/etc/systemd/system/-.slice.d/10-oomd-root-slice-defaults.conf` (ManagedOOMSwap=auto) and the marker `/etc/systemd/system/systemd-oomd.service.d/90-oomd-dropins-started.conf` (0644 root; the marker exists only when `on` found oomd inactive).
    - Without the package (`systemctl list-unit-files systemd-oomd.service` empty): `on` exits 12 and writes nothing; the owner installs the package first. [unverified: the real list-unit-files answers empty with rc 0 for an absent unit under --no-legend; settle: run it on a host without the package.]
    - After `on`: `systemctl is-active systemd-oomd` = active; `/etc/systemd/system/-.slice.d/10-oomd-root-slice-defaults.conf` reads as bytes `[Slice]` then `ManagedOOMSwap=auto` (`cat` of the file, not `systemctl show -.slice -p ManagedOOMSwap`: `auto` is systemd's default, so the effective value reads `auto` with or without the row and cannot go red) [guess, settle V21: the owner's read of bigboy's two files settles row 2's bytes (G1)]; the drop-in values reach a RUNNING user manager after `daemon-reload` [guess G5; settle: if `systemctl show user@<uid>.service -p ManagedOOMMemoryPressure` below still reads the old value after `on`, the C7 acts need a user-manager restart, which is a finding]. `on` again: `find /etc/systemd -newer <stamp>` lists nothing.
    - LAYERING (CTO C-OOMD-PLAN; C-OOMD-NO-IS-INVALID, design:108 vs :752 both govern): with `on` done (row 1 present) AND seed-host's `user@<T>.service.d/90-temper.conf` (`ManagedOOMMemoryPressure=auto`, S2) in place, read both values: `systemctl show user@<T>.service -p ManagedOOMMemoryPressure` = `auto` (T = uid temper; systemd accepts only `auto` and `kill`, so `=no` would be ignored with "Invalid syntax, ignoring" and T would read `kill`; the instance drop-in `user@<T>.service.d` and the later name `90-temper` replace the template's `kill` from `10-oomd`) and `systemctl show user@<owner-uid>.service -p ManagedOOMMemoryPressure` = `kill` (the owner's login keeps oomd's default). A failing input: 90-temper.conf with `=no` or absent (T reads `kill`), or a file named so that it sorts before 10-oomd (T reads `kill`): either is a finding.
    - After `off`: the three files are gone and `show user@<owner-uid>.service -p ManagedOOMMemoryPressure` is back to its value before `on`; `systemctl is-active systemd-oomd` = inactive iff it was inactive before `on` (an oomd that ran before is left running); the directories remain (empty, inert); an owner file next to the rows (e.g. `50-owner.conf`) is untouched.
    - A symlink at `/etc/systemd/system/user@.service.d` (or either other unit directory) makes `on` and `off` exit 12 with nothing written or removed. With `OOMD_ANCHOR` set in the environment, uid 0 is refused by root-io (the seam), and a non-seam run ignores `OOMD_ROOT` and `OOMD_BIN`: confirm by `OOMD_BIN=/tmp/x oomd-dropins off` on a host with no rows: it still calls /usr/bin/systemctl only (read nothing, change nothing).
    - The gate's C7 acts: `sudo temper-gate C7 -- ...` act `oomd-dropins on` and `off` exit 0 here; with the program renamed away both exit 83 (absent program, never a fallback).
