# temper-provision: rehearsal-host checks (B5 r1)

The fake root and fake tools in `temper-dist` cannot show these. Run each on a REBUILT Debian rehearsal host (a disposable cloud host, never a live one),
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
6. useradd on an existing /home/temper (a re-image that kept the home): the exit code and message, and that the script refuses before it.
7. visudo: `visudo --check --file /run/temper-provision/temper-gate` (the check copy, root-owned dir 0700) accepts the one line and rejects a malformed one; after the final write `visudo --check` on the whole configuration passes, and a failure there is reported naming /etc/sudoers.d/temper-gate.
8. loginctl enable-linger temper creates /var/lib/systemd/linger/temper.
9. seed-host (S2, another lane): (a) the ledger line it appends has the word `seed-host` as its SECOND field (the provisioner's done-marker; a guess until
   S2 lands), (b) it rewrites `<A>` in /etc/temper/host-gates.rows (the script accepts any non-space token at each `<A>`, nothing else), (c) it
   writes /etc/systemd/system/temper.slice with MemoryMax and `Delegate=yes`, and the provisioner never does.
10. root-io owner rule: a component owned by another uid (/etc/temper owned by uid 1001) is refused by root-io's walk (rc 12) before any write.
11. The provisioner record /etc/temper/provisioned (root, 0644) holds `temper <uid>` and `tpc <uid>` after a fresh run, and a second run leaves it unchanged.
12. sshd (C-B5-KEYS-MODE 1): `sshd -t` passes with /etc/ssh/sshd_config.d/90-temper-login.conf in place; `sshd -T -C user=temper,host=x,addr=127.0.0.1` prints
    `authorizedkeysfile /etc/ssh/authorized_keys/temper`; after `systemctl reload ssh` a login as temper with the provisioned key succeeds and a key line placed
    in ~temper/.ssh/authorized_keys is NOT honoured. A host whose sshd_config has no `Include /etc/ssh/sshd_config.d/*.conf` line is refused (never edited).
13. mirror (C-B5-GAPS2 Q1b): `setpriv --reuid=temper --regid=temper --init-groups /usr/bin/git clone --mirror https://github.com/<repo>.git` works with the fixed
    environment on the host (setpriv present, HOME=~temper), the result is owned by temper, and a rerun prints `plan mirror SKIP`. A path that exists and is not a
    bare repository is refused and left as it is.
14. admins: /etc/temper/admins is root-only (0600) and empty on a cloud host.
15. `--tip` names a commit present in `--src`; a working-tree edit of `--src` changes nothing that is installed (root-io reads git objects only).
16. terms (C-B5-LEDGER-VALUES-R): `--host NAME` names a file `ops/v2/provision/terms/NAME.toml` at `--tip`; it is installed as /etc/temper/terms (0644) and read back through
    root-io, which must give the blob's bytes. A commit without the file is refused `terms-absent` before any write (the register row `terms` in
    gate/rows/required-host.tsv holds the rehearsal until each cutover host's file is committed). The ledger line is `<UTC> provision <md5 of the installed (substituted)
    rows> <md5 terms> <md5 of the unsubstituted rows at --tip> <tip>`, appended iff the run changes a host byte: a rerun whose steps are all SKIP appends nothing.
