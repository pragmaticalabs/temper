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
7. visudo: `visudo --check --file /etc/sudoers.d/.temper-gate.new` accepts the one line and rejects a malformed one, with no write to /etc/sudoers.
8. loginctl enable-linger temper creates /var/lib/systemd/linger/temper.
9. seed-host (S2, another lane): (a) the ledger line it appends has the word `seed-host` as its SECOND field (the provisioner's done-marker; a guess until
   S2 lands), (b) it rewrites `<A>` in /etc/temper/host-gates.rows (the script accepts any non-space token at each `<A>`, nothing else), (c) it
   writes /etc/systemd/system/temper.slice with MemoryMax and `Delegate=yes`, and the provisioner never does.
10. S1 owner half (needs root to chown): a component owned by another uid (/etc/temper owned by uid 1001, an old owner of /home/temper) is refused
    once the shared root-io helper lands (phase 2).
11. The provisioner record /etc/temper/provisioned (root, 0644) holds `temper <uid>` and `tpc <uid>` after a fresh run, and a second run leaves it unchanged.
