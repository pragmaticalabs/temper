package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.assertj.core.api.SoftAssertions;

import static org.assertj.core.api.Assertions.assertThat;


/// The provisioner's claims, each one a method over a script path, so the same assertion runs against the real script (must pass)
/// and against a mutant of it (must throw: `ProvisionMutantTest`). A scenario that no mutant can turn red proves nothing.
final class ProvisionScenarios {
    /// The steps in the order the script runs them.
    static final List<String> STEPS = List.of("packages", "toolchain", "allow-lists", "user-temper", "linger", "user-tpc", "login-key", "mirror", "gate-files",
                                              "terms-tree", "sudoers", "sudoers-update", "etc-temper", "seed-host", "ledger");
    /// `a` must run before `b`, with the reason. Every step is named in at least one pair, so moving any step past its partner is a violation.
    static final List<String[]> BEFORE = List.of(
            new String[] {"packages", "user-temper", "newuidmap and newgidmap exist before the first subuid user"},
            new String[] {"packages", "toolchain", "one apt-get at a time: the toolchain's git install reads the package database the packages step has just changed"},
            new String[] {"toolchain", "mirror", "the mirror step runs git, which the toolchain step installs"},
            new String[] {"allow-lists", "user-temper", "temper never has a window in which it may schedule"},
            new String[] {"user-temper", "linger", "linger names a user that exists"},
            new String[] {"user-temper", "user-tpc", "temper's uid is allocated first, so <T> is the same on every rebuilt host"},
            new String[] {"user-temper", "login-key", "the key lands in a home that belongs to temper"},
            new String[] {"user-temper", "etc-temper", "<T> is read from the passwd line"},
            new String[] {"user-temper", "mirror", "git runs AS a uid that exists, in its own home"},
            new String[] {"mirror", "seed-host", "the agent's mirror exists before seed-host starts the host"},
            new String[] {"user-temper", "sudoers", "the line names a user that exists"},
            new String[] {"gate-files", "sudoers", "the line never points at an absent broker"},
            new String[] {"gate-files", "sudoers-update", "the rule never points at an absent entrypoint: the LIB move brings it"},
            new String[] {"sudoers-update", "seed-host", "the owner's update path is in place before seed-host acts"},
            new String[] {"gate-files", "terms-tree", "the ops/v2 tree install prunes LIB/terms, so the terms tree lands after it"},
            new String[] {"terms-tree", "seed-host", "seed-host runs LIB/terms/temper-terms, which must be installed before it acts (B1)"},
            new String[] {"gate-files", "ledger", "the ledger pins installed bytes, the gate's among them"},
            new String[] {"etc-temper", "ledger", "the ledger pins the installed inputs"},
            new String[] {"seed-host", "ledger", "the ledger line is the LAST line and describes what seed-host left in the rows (C-V247-R1 addendum a)"},
            new String[] {"sudoers", "seed-host", "the gate is usable before seed-host acts"},
            new String[] {"login-key", "seed-host", "the host is reachable as temper before seed-host acts"});
    static final Pattern ACT = Pattern.compile("^act  (\\S+) done$", Pattern.MULTILINE);
    static final String V1 = "aether";
    static final Pattern PLAN = Pattern.compile("^plan (\\S+)\\s", Pattern.MULTILINE);
    /// The foreign-state inputs, one per guard: each must be refused with nothing written (L2 F3).
    static final List<String> FOREIGN = List.of("uid tpc not ours", "unlocked recorded temper", "unlocked recorded tpc", "cron.allow other content",
                                                "at.allow other content", "symlinked authorized_keys", "foreign gate lib file", "foreign terms before uid temper",
                                                "foreign ledger line 1", "ledger line 1 is gate", "ledger line 1 is restore", "ledger line 1 is an unknown word",
                                                "rows differ after a run", "mirror is not a bare repository");

    private ProvisionScenarios() {}

    static ProvisionFixture fresh(Path work, ProvisionFixture.Kit kit) throws IOException, InterruptedException {
        var f = new ProvisionFixture(work, kit);

        f.writeTools();

        return f;
    }

    static ProvisionFixture fresh(Path work) throws IOException, InterruptedException {
        var f = new ProvisionFixture(work);

        f.writeTools();

        return f;
    }

    static List<String> actOrder(String out) {
        var found = new ArrayList<String>();
        var m = ACT.matcher(out);

        while (m.find()) {
            found.add(m.group(1));
        }

        return found;
    }

    /// Live on a fresh root: exit 0, every step done, the declared order, the steps' results.
    static void freshLive(Path script, Path work) throws Exception {
        var f = fresh(work);
        var r = f.live(script);

        assertThat(r.rc()).as("<<RUN-CRASH freshLive r rc>> %s", r.out()).isZero();

        var order = actOrder(r.out());

        // #307 F3: terms-tree never acts (LIB/terms arrives with gate-files' LIB move); its place in the plan is pinned by orderIsDeclared
        assertThat(order).as("<<freshLive steps acted>>").containsExactlyInAnyOrderElementsOf(STEPS.stream().filter(s -> !s.equals("terms-tree")).toList());

        for (var pair : BEFORE) {
            if (List.of(pair).contains("terms-tree")) {
                continue;
            }
            assertThat(order.indexOf(pair[0])).as("<<order %s before %s>> %s%n%s", pair[0], pair[1], pair[2], r.out()).isLessThan(order.indexOf(pair[1]));
        }

        assertThat(f.traceText().strip().lines().filter(l -> !l.startsWith("seed-host sees")).reduce((a, b) -> b)).as("<<freshLive seed-host is the last act>>").contains("seed-host apply");
    }

    /// The result of a fresh live run: no v1 identity in anything the provisioner wrote, the substitutions and the ledger exact.
    static void result(Path script, Path work) throws Exception {
        var f = fresh(work);

        for (var owner : List.of("backup", "temper", V1)) {
            f.plant("var/spool/cron/crontabs/" + owner, "# crontab of " + owner + "\n");
        }

        var r = f.live(script);

        assertThat(r.rc()).as("<<RUN-CRASH result r rc>> %s", r.out()).isZero();

        var root = f.root;
        var cron = Files.readString(root.resolve("etc/cron.allow"));
        var at = Files.readString(root.resolve("etc/at.allow"));
        var rows = Files.readString(root.resolve("etc/temper/host-gates.rows"));
        var passwd = Files.readString(root.resolve("etc/passwd"));
        var temperUid = passwd.lines().filter(l -> l.startsWith("temper:")).findFirst().orElseThrow().split(":")[2];

        assertThat(cron).as("<<result allow lists>>").isEqualTo("backup\nroot\n");
        assertThat(at).isEqualTo("backup\nroot\n");
        assertThat(rows).contains("uid " + temperUid).contains("sha256:" + ProvisionFixture.DIGEST).doesNotContain("<T>").doesNotContain("<D>");
        assertThat(Files.readString(root.resolve("etc/temper/terms"))).as("<<result terms file is the commit's blob for the host>>").isEqualTo(ProvisionFixture.TERMS);
        assertThat(Files.exists(root.resolve("etc/temper/standing"))).as("<<result no standing file>>").isFalse();
        assertThat(Files.exists(root.resolve("etc/temper/hosts.map"))).as("<<result hosts.map is dropped (C-134N 2)>>").isFalse();
        assertThat(Files.readString(root.resolve("etc/temper/admins"))).as("<<result admins holds the invoking owner and nobody else (C-V276-R1 2)>>").isEqualTo("owner\n");
        assertThat(java.nio.file.Files.getPosixFilePermissions(root.resolve("etc/temper/admins"))).as("<<result admins is root-only>>")
                                                                                                       .isEqualTo(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        assertThat(Files.exists(root.resolve("etc/systemd/system/user-" + temperUid + ".slice.d/90-temper.conf"))).as("<<result the user slice cap is seed-host's alone (C-SH-PLAN 6)>>").isFalse();
        assertThat(Files.readString(root.resolve("etc/ssh/authorized_keys/temper"))).as("<<result login key at the root-owned path>>").isEqualTo(ProvisionFixture.KEY + "\n");
        assertThat(Files.exists(root.resolve("home/temper/.ssh"))).as("<<result nothing under ~temper/.ssh>>").isFalse();
        assertThat(Files.readString(root.resolve("etc/ssh/sshd_config.d/90-temper-login.conf"))).as("<<result sshd drop-in>>")
                                                                                              .isEqualTo("Match User temper\nAuthorizedKeysFile /etc/ssh/authorized_keys/%u\nClientAliveInterval 15\nClientAliveCountMax 3\nAllowTcpForwarding remote\nAllowStreamLocalForwarding no\nPermitTunnel no\nPermitUserRC no\n");
        assertThat(Files.readString(root.resolve("etc/ssh/sshd_config"))).as("<<result sshd_config is never edited>>").doesNotContain("temper");
        assertThat(Files.readString(root.resolve("etc/subuid"))).startsWith("temper:");

        var ledger = Files.readString(root.resolve("etc/temper/ledger")).lines().toList();

        assertThat(ledger.stream().map(l -> l.split(" ")[1]).toList()).as("<<result ledger: the bootstrap's LIB line, seed-host's, the ledger step's (CTO pick (a))>>")
                                                                 .containsExactly("provision", "seed-host", "provision");

        var fields = ledger.get(2).split(" ");

        assertThat(fields).as("<<result ledger line is the 6-field form>>").hasSize(6);
        assertThat(fields[0]).as("<<result ledger UTC>>").matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z");
        assertThat(fields[1]).isEqualTo("provision");
        assertThat(fields[2]).as("<<result ledger md5 rows (the substituted bytes as installed)>>").isEqualTo(md5(rows));
        assertThat(fields[3]).as("<<result ledger md5 terms (the blob's)>>").isEqualTo(md5(ProvisionFixture.TERMS));
        assertThat(fields[4]).as("<<result ledger rev (md5 of the unsubstituted rows at the tip)>>").isEqualTo(md5(Files.readString(f.src.resolve("ops/v2/gate/rows/host-gates.rows"))));
        assertThat(fields[2]).as("<<result substituted and unsubstituted rows differ>>").isNotEqualTo(fields[4]);
        assertThat(fields[5]).as("<<result ledger sha is --tip>>").isEqualTo(f.tip());
        assertThat(ledger.get(0).split(" ")[5]).as("<<result the bootstrap's line names the tip>>").isEqualTo(f.tip());

        for (var rel : List.of("etc/cron.allow", "etc/at.allow", "etc/sudoers.d/temper-gate", "etc/subuid", "etc/subgid", "etc/ssh/authorized_keys/temper", "etc/ssh/sshd_config.d/90-temper-login.conf",
                               "etc/temper/ledger")) {
            assertThat(Files.readString(root.resolve(rel)).toLowerCase()).as(rel).doesNotContain(V1);
        }

        assertThat(passwd.toLowerCase()).doesNotContain(V1);
    }

    /// A second live run: every step SKIP, no act, the root unchanged, no mutating tool call.
    static void secondRunSkips(Path script, Path work) throws Exception {
        var f = fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH secondRunSkips first run rc>>").isZero();

        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(script);

        assertThat(r.rc()).as("<<secondRunSkips r rc>> %s", r.out()).isZero();
        assertThat(actOrder(r.out())).as("<<secondRunSkips acts nothing>> %s", r.out()).isEmpty();

        for (var step : STEPS) {
            assertThat(r.out()).as(step).containsPattern("plan " + step + "\\s+SKIP");
        }

        assertThat(f.snapshot()).as("<<secondRunSkips root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).isEqualTo(traceBefore);
    }

    /// Dry (no --live): the plan is printed, nothing is written, no mutating tool is called.
    static void dryWritesNothing(Path script, Path work) throws Exception {
        var f = fresh(work);
        var before = f.snapshot();
        var r = f.dry(script);

        assertThat(r.rc()).as("<<dryWritesNothing r rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<dryWritesNothing banner>>").contains("DRY: nothing written");

        for (var step : STEPS) {
            // #307 F3: terms-tree is a check; on a fresh host LIB/terms arrives with gate-files' LIB move
            assertThat(r.out()).containsPattern("plan " + step + (step.equals("terms-tree") ? "\\s+SKIP\\s+installed with the LIB move" : "\\s+DO"));
        }

        assertThat(f.snapshot()).as("<<dryWritesNothing root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<dryWritesNothing no tool called>>").isEmpty();
    }

    /// A uid temper this provisioner did not make: refused, the root untouched.
    static void foreignTemperRefused(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.appendPasswd("temper:x:1005:1005:somebody else:/home/temper:/bin/bash");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<foreignTemperRefused r rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).contains("uid temper exists");
        assertThat(f.snapshot()).as("<<foreignTemperRefused root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<foreignTemperRefused no tool called>>").isEmpty();
    }

    /// A foreign state met by a LATER step (a sudoers file that is not ours) is found in the plan pass: nothing was written by the earlier steps.
    static void foreignFileRefusedBeforeAnyWrite(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.plant("etc/sudoers.d/temper-gate", "temper ALL=(ALL) NOPASSWD: ALL\n");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<foreignFileRefusedBeforeAnyWrite r rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).containsPattern("plan sudoers\\s+REFUSE");
        assertThat(f.snapshot()).as("<<foreignFileRefusedBeforeAnyWrite root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<foreignFileRefusedBeforeAnyWrite no tool called>>").isEmpty();
    }

    /// seed-host absent: refused before any write, and no stub appears.
    static void seedHostAbsentRefused(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.removeSeedHost();

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<seedHostAbsentRefused r rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).contains("seed-host");
        assertThat(f.snapshot()).as("<<seedHostAbsentRefused root unchanged>>").isEqualTo(before);
        assertThat(Files.exists(f.root.resolve("usr/local/lib/temper-v2/provision/seed-host"))).as("<<seedHostAbsentRefused nothing installed>>").isFalse();
        assertThat(f.traceText()).as("<<seedHostAbsentRefused no tool called>>").isEmpty();
    }

    /// A tool whose `--help` lacks a flag the provisioner uses: refused in the preflight.
    static void flagAbsentRefused(Path script, Path work) throws Exception {
        var f = new ProvisionFixture(work).without("useradd", "--create-home");

        f.writeTools();

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<flagAbsentRefused r rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).contains("--create-home");
        assertThat(f.snapshot()).as("<<flagAbsentRefused root unchanged>>").isEqualTo(before);
    }

    /// `visudo --check --file` runs on the check copy under /run/temper-provision, before the sudoers file exists; a rejection leaves no sudoers file.
    static void visudoGuardsTheLine(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("visudo.reject");

        var r = f.live(script);

        assertThat(r.rc()).as("<<visudoGuardsTheLine r rc>> %s", r.out()).isEqualTo(4);
        assertThat(Files.exists(f.root.resolve("etc/sudoers.d/temper-gate"))).as("<<a rejected sudoers copy leaves no final file>>").isFalse();
        assertThat(f.traceText()).as("<<visudo runs before the final file exists>>").contains("visudo copy final-absent " + f.root.resolve("run/temper-provision/")).doesNotContain("final-present");
        assertThat(f.traceText()).as("<<the whole configuration is never checked after a rejected copy>>").doesNotContain("visudo whole");
    }

    /// A step that fails (sshd -t) ends the run with exit 4; after the cause is gone the next run SKIPs what was done and finishes the rest.
    static void resumes(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("sshd.reject");

        var first = f.live(script);

        assertThat(first.rc()).as("<<resumes first rc>> %s", first.out()).isEqualTo(4);
        assertThat(actOrder(first.out())).contains("user-temper").doesNotContain("login-key", "seed-host");

        f.unflag("sshd.reject");

        var second = f.live(script);

        assertThat(second.rc()).as("<<resumes second rc>> %s", second.out()).isZero();
        assertThat(second.out()).as("<<resumes second plan>>").containsPattern("plan user-temper\\s+SKIP").containsPattern("plan login-key\\s+DO");
        assertThat(actOrder(second.out())).doesNotContain("user-temper", "packages");
        assertThat(actOrder(second.out())).contains("login-key", "seed-host");
    }

    /// `--tip` naming a commit the source does not hold: REFUSE (root-io show-from-commit hashes the commit), nothing written.
    static void wrongTipRefused(Path script, Path work) throws Exception {
        var f = fresh(work);
        var before = f.snapshot();
        var r = f.provisionWithTip(script, "0".repeat(40), "--live");

        assertThat(r.rc()).as("<<wrongTipRefused r rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<wrongTipRefused root unchanged>>").isEqualTo(before);
    }

    /// Dry run: the plan lists the steps in the declared order. Every violated pair is reported by its own label, so a mutant that swaps one
    /// pair is shown to die by THAT pair's assertion, and a swap cannot die on a fake tool that needs the earlier step (L2 F1, F7).
    static void orderIsDeclared(Path script, Path work) throws Exception {
        var f = fresh(work);
        var r = f.dry(script);
        // the order is read before the exit code (#307 F3): terms-tree's plan reads gate-files' (the LIB move), so a swapped order refuses in the plan
        var order = new ArrayList<String>();
        var m = PLAN.matcher(r.out());

        while (m.find()) {
            order.add(m.group(1));
        }

        assertThat(order).as("<<orderIsDeclared steps planned>>").containsExactlyInAnyOrderElementsOf(STEPS);

        var soft = new SoftAssertions();

        for (var pair : BEFORE) {
            soft.assertThat(order.indexOf(pair[0])).as("<<order %s before %s>> %s", pair[0], pair[1], pair[2]).isLessThan(order.indexOf(pair[1]));
        }

        soft.assertAll();
        assertThat(r.rc()).as("<<RUN-CRASH orderIsDeclared rc>> %s", r.out()).isZero();
    }

    /// The package set, the subuid range and the subgid flag are exactly the ones the design names (L2 F2). The trace is read BEFORE the exit
    /// code: the script's own post-check can turn a dropped flag into a crash, and a crash is not the assertion that pins the flag.
    static void packagesAndSubidRange(Path script, Path work) throws Exception {
        var f = fresh(work);
        var r = f.live(script);
        var trace = f.traceText();

        assertThat(trace).as("<<packages exact set>>").contains("apt-get install -y --allow-downgrades uidmap slirp4netns passt docker-ce=5:29.10.1-1~ubuntu.24.04~noble docker-ce-cli=5:29.10.1-1~ubuntu.24.04~noble docker-ce-rootless-extras=5:29.10.1-1~ubuntu.24.04~noble\n");
        assertThat(trace).as("<<subuid and subgid range flags>>").contains("usermod --add-subuids 100000-165535 --add-subgids 100000-165535 temper\n");
        assertThat(r.rc()).as("<<RUN-CRASH packagesAndSubidRange rc>> %s", r.out()).isZero();
        assertThat(Files.readString(f.root.resolve("etc/subuid"))).as("<<subuid range>>").isEqualTo("temper:100000:65536\n");
        assertThat(Files.readString(f.root.resolve("etc/subgid"))).as("<<subgid range>>").isEqualTo("temper:100000:65536\n");
    }

    /// A foreign state: REFUSE (rc 3), the root and the tool trace exactly as they were. `input` is one of `FOREIGN`.
    static void foreignRefused(String input, Path script, Path work) throws Exception {
        var f = fresh(work);

        if (List.of("symlinked authorized_keys", "foreign ledger line 1", "ledger line 1 is gate", "ledger line 1 is restore", "ledger line 1 is an unknown word", "rows differ after a run", "mirror is not a bare repository").contains(input)) {
            assertThat(f.live(script).rc()).as("<<RUN-CRASH foreign setup>>").isZero();
        }

        switch (input) {
            case "uid tpc not ours" -> f.appendPasswd("tpc:x:1002:1002:somebody else:/nonexistent:/usr/sbin/nologin");
            case "unlocked recorded temper" -> {
                f.appendPasswd("temper:x:1005:1005:temper (provisioned):/home/temper:/bin/bash");
                f.appendShadow("temper:$6$salt$hash:19000:0:99999:7:::");
                f.plant("etc/temper/provisioned", "temper 1005\n");
            }
            case "unlocked recorded tpc" -> {
                f.appendPasswd("tpc:x:1006:1006:temper drift scratch (provisioned):/nonexistent:/usr/sbin/nologin");
                f.appendShadow("tpc:$6$salt$hash:19000:0:99999:7:::");
                f.plant("etc/temper/provisioned", "tpc 1006\n");
            }
            case "cron.allow other content" -> f.plant("etc/cron.allow", "somebody\n");
            case "at.allow other content" -> f.plant("etc/at.allow", "somebody\n");
            case "symlinked authorized_keys" -> f.symlink("etc/ssh/authorized_keys/temper", f.root.resolve("etc/passwd"));
            case "foreign gate lib file" -> f.plant("usr/local/lib/temper-v2/gate/lib/drift-read", "#!/bin/sh\n# not ours\n");
            case "foreign terms before uid temper" -> f.plant("etc/temper/terms", "x y z\n");
            case "foreign ledger line 1" -> lineOneAct(f, "provisioX");
            // C-V247-G2 (3): line 1 is a `provision` or a `seed-host` line and no other act id
            case "ledger line 1 is gate" -> lineOneAct(f, "gate");
            case "ledger line 1 is restore" -> lineOneAct(f, "restore");
            case "ledger line 1 is an unknown word" -> lineOneAct(f, "frobnicate");
            case "rows differ after a run" -> f.plant("etc/temper/host-gates.rows", "# not the provisioner's rows\n");
            case "mirror is not a bare repository" -> {
                var mirror = f.root.resolve("home/temper/.temper/mirror/pragmaticalabs/pragmatica.git");

                Files.writeString(mirror.resolve("HEAD"), "not a repository\n");
                Files.delete(mirror.resolve("config"));
            }
            default -> throw new IllegalArgumentException(input);
        }

        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(script);

        assertThat(r.rc()).as("<<foreign %s rc>> %s", input, r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<foreign %s root unchanged>>", input).isEqualTo(before);
        assertThat(f.traceText()).as("<<foreign %s no tool called>>", input).isEqualTo(traceBefore);
    }

    private static void lineOneAct(ProvisionFixture f, String act) throws IOException {
        var ledger = f.root.resolve("etc/temper/ledger");

        var lines = new ArrayList<>(Files.readAllLines(ledger));

        lines.set(0, lines.get(0).replaceFirst(" [^ ]+ ", " " + act + " "));
        Files.write(ledger, lines);
    }

    /// The ledger holds line 1 only (seed-host never ran, or left nothing): seed-host runs. Checked on the ledger text, independent of what the fake
    /// seed-host writes (L2 F6).
    static void seedHostRunsWhenTheLedgerHasOnlyLineOne(Path script, Path work) throws Exception {
        var f = fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seed rule setup>>").isZero();

        var ledger = f.root.resolve("etc/temper/ledger");

        Files.writeString(ledger, Files.readString(ledger).lines().filter(l -> l.split(" ")[1].equals("provision")).reduce((x, y) -> y).orElseThrow() + "\n");

        var r = f.live(script);

        assertThat(r.out()).as("<<seed-host runs on line 1 alone>>").containsPattern("plan seed-host\\s+DO");
        assertThat(f.traceText().lines().filter(l -> l.equals("seed-host apply")).count()).as("<<seed-host was called again>>").isEqualTo(2);
    }

    /// The ledger holds a seed-host line written by hand, not by the fake, whose terms md5 is the installed terms': seed-host is SKIP and is not called again.
    static void seedHostIsSkippedOnASeedHostLine(Path script, Path work) throws Exception {
        var f = fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seed rule setup>>").isZero();

        var ledger = f.root.resolve("etc/temper/ledger");
        var provision = Files.readString(ledger).lines().filter(l -> l.split(" ")[1].equals("provision")).reduce((x, y) -> y).orElseThrow();
        var fields = provision.split(" ");

        Files.writeString(ledger, provision + "\n2026-02-02T00:00:00Z seed-host " + fields[2] + " " + fields[3] + " by-hand " + fields[5] + "\n");

        var r = f.live(script);

        assertThat(r.out()).as("<<seed-host is skipped on a seed-host line>>").containsPattern("plan seed-host\\s+SKIP");
        assertThat(f.traceText().lines().filter(l -> l.equals("seed-host apply")).count()).as("<<seed-host was not called again>>").isEqualTo(1);
    }

    static void refusedUntouched(ProvisionFixture f, Path script, String label) throws Exception {
        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(script);

        assertThat(r.rc()).as("<<%s rc>> %s", label, r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<%s root unchanged>>", label).isEqualTo(before);
        assertThat(f.traceText()).as("<<%s no tool called>>", label).isEqualTo(traceBefore);
    }

    record Range(String owner, long start, long count) {
        boolean overlaps(Range o) {
            return start < o.start + o.count && o.start < start + count;
        }
    }

    static List<Range> ranges(Path file) throws IOException {
        var found = new ArrayList<Range>();

        if (Files.exists(file)) {
            for (var line : Files.readAllLines(file)) {
                var f = line.split(":");

                found.add(new Range(f[0], Long.parseLong(f[1]), Long.parseLong(f[2])));
            }
        }

        return found;
    }

    static void appendAndCommit(ProvisionFixture f, String relative, String line) throws Exception {
        var p = f.src.resolve(relative);

        Files.writeString(p, Files.readString(p) + line);
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "open conflict");
    }

    static void sliceIsSeedHostsAlone(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("seed.faithful");

        var r = f.live(script);

        assertThat(r.rc()).as("<<RUN-CRASH S3 rc>> %s", r.out()).isZero();
        assertThat(f.traceText()).as("<<S3 the provisioner wrote temper.slice before seed-host>>").contains("seed-host sees temper.slice absent");

        var slice = Files.readString(f.root.resolve("etc/systemd/system/temper.slice"));

        assertThat(slice).as("<<S3 the slice at the end is seed-host's>>").contains("MemoryMax=seed").contains("Delegate=yes");
    }

    static void foreignSliceIsNeverOverwritten(Path script, Path work) throws Exception {
        var f = fresh(work);
        var foreign = "[Unit]\nDescription=somebody else's slice\n\n[Slice]\nMemoryMax=1G\n";

        f.plant("etc/systemd/system/temper.slice", foreign);

        var before = f.snapshot();
        var r = f.live(script);

        if (r.rc() == 3) {
            assertThat(f.snapshot()).as("<<S3 foreign slice, refused: root unchanged>>").isEqualTo(before);

            return;
        }

        assertThat(r.rc()).as("<<S3 foreign slice rc>> %s", r.out()).isZero();
        assertThat(f.traceText()).as("<<S3 the provisioner overwrote a foreign temper.slice>>").contains("seed-host sees temper.slice " + md5(foreign));
    }

    static void rangeNeverOverlaps(String holder, Path script, Path work) throws Exception {
        var f = fresh(work);

        for (var file : holder.equals("both") ? List.of("etc/subuid", "etc/subgid") : List.of(holder)) {
            f.plant(file, "foo:100000:65536\n");
        }

        var before = f.snapshot();
        var r = f.live(script);

        if (r.rc() == 3) {
            assertThat(f.snapshot()).as("<<item1 %s refused: root unchanged>>", holder).isEqualTo(before);

            return;
        }

        assertThat(r.rc()).as("<<item1 %s is a REFUSE or a free range>> %s", holder, r.out()).isZero();

        for (var file : List.of("etc/subuid", "etc/subgid")) {
            var all = ranges(f.root.resolve(file));
            var mine = all.stream().filter(x -> x.owner().equals("temper")).toList();
            var others = all.stream().filter(x -> !x.owner().equals("temper")).toList();

            assertThat(mine).as("<<item1 temper has a range in %s>>", file).isNotEmpty();
            assertThat(mine).as("<<item1 temper's range in %s overlaps another user's>>", file).noneMatch(m -> others.stream().anyMatch(m::overlaps));
        }
    }

    static void staleRangeRefused(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.plant("etc/subuid", "temper:100000:65536\n");
        f.plant("etc/subgid", "temper:100000:65536\n");
        refusedUntouched(f, script, "item1 stale temper range");
    }

    static void rerunAfterSeedHostSkips(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("seed.faithful");
        assertThat(f.live(script).rc()).as("<<RUN-CRASH item2 first run>>").isZero();

        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(script);

        assertThat(r.rc()).as("<<item2 rerun rc>> %s", r.out()).isZero();
        assertThat(actOrder(r.out())).as("<<item2 rerun acts nothing>> %s", r.out()).isEmpty();
        assertThat(f.snapshot()).as("<<item2 rerun root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<item2 rerun no tool called>>").isEqualTo(traceBefore);
    }

    static void failedSeedHostResumes(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("seed.faithful");
        f.flag("seed.fail");

        var first = f.live(script);

        assertThat(first.rc()).as("<<item2 failed seed-host rc>> %s", first.out()).isEqualTo(4);
        f.unflag("seed.fail");

        var second = f.live(script);

        assertThat(second.rc()).as("<<item2 resume rc>> %s", second.out()).isZero();
        assertThat(f.traceText().lines().filter(l -> l.equals("seed-host apply")).count()).as("<<item2 seed-host called again>>").isEqualTo(2);
    }

    static void noopSeedHostIsNotDone(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("seed.noop");

        var r = f.live(script);

        assertThat(r.rc()).as("<<item2 seed-host noop rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<item2 DONE not printed>>").doesNotContain("DONE tip");
    }

    static void openConflictRefused(String input, Path script, Path work) throws Exception {
        var f = fresh(work);
        var rows = "ops/v2/gate/rows/host-gates.rows";

        switch (input) {
            case "rows: pre row carries <A>" -> appendAndCommit(f, rows, "pre: test -d /home/<A> | target: uid <T>\n");
            case "rows: own row carries <A>" -> appendAndCommit(f, rows, "own: <A> | target: uid <T>\n");
            case "rows: indented act carries <A>" -> appendAndCommit(f, rows, "  act: gate /usr/bin/chown <A> /x | target: uid <T>\n");
            default -> throw new IllegalArgumentException(input);
        }

        refusedUntouched(f, script, "item3 " + input);
    }

    static void lookalikeTemperRefused(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.appendPasswd("temper:x:1005:1005:temper (provisioned):/home/temper:/bin/bash");
        f.appendShadow("temper:!:19000:0:99999:7:::");
        refusedUntouched(f, script, "item4 lookalike temper");
    }

    static void replacedUidRefused(String name, Path script, Path work) throws Exception {
        var f = fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH item4 first run>>").isZero();

        var passwd = f.root.resolve("etc/passwd");
        var lines = new ArrayList<String>();

        for (var line : Files.readAllLines(passwd)) {
            var fields = line.split(":", -1);

            if (fields[0].equals(name)) {
                fields[2] = "4242";
                fields[3] = "4242";
            }

            lines.add(String.join(":", fields));
        }

        Files.write(passwd, lines);

        if (name.equals("temper")) {
            // everything the uid fed into (rows, ledger md5) is made consistent with the NEW uid, so the only thing left that can refuse is the identity
            var rows = f.root.resolve("etc/temper/host-gates.rows");
            var newRows = Files.readString(rows).replace("1001", "4242");
            var ledger = f.root.resolve("etc/temper/ledger");
            var ledgerLines = new ArrayList<>(Files.readAllLines(ledger));
            var last = ledgerLines.size() - 1;
            var fields = ledgerLines.get(last).split(" ");

            fields[2] = md5(newRows);
            ledgerLines.set(last, String.join(" ", fields));
            Files.writeString(rows, newRows);
            Files.write(ledger, ledgerLines);
        }

        refusedUntouched(f, script, "item4 replaced " + name);
    }

    static void sudoTargetIsThePlanPath(Path script, Path work) throws Exception {
        var f = fresh(work);
        var r = f.live(script);

        assertThat(r.rc()).as("<<RUN-CRASH item5 rc>> %s", r.out()).isZero();
        assertThat(Files.readString(f.root.resolve("etc/sudoers.d/temper-gate"))).as("<<item5 sudoers line>>")
                                                                                  .isEqualTo("temper ALL=(root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n");
        assertThat(Files.readString(f.root.resolve("usr/local/lib/temper-v2/gate/temper-gate"))).as("<<item5 the broker is at the sudo target>>")
                                                                                             .isEqualTo(f.srcGit("show", "HEAD:ops/v2/gate/temper-gate").out());
        assertThat(Files.isExecutable(f.root.resolve("usr/local/lib/temper-v2/gate/temper-gate"))).as("<<item5 the broker is executable>>").isTrue();
    }

    static void otherAppenderIsNotSeedHostDone(Path script, Path work) throws Exception {
        var f = fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH item10 setup>>").isZero();

        var ledger = f.root.resolve("etc/temper/ledger");

        Files.writeString(ledger, Files.readString(ledger).lines().filter(l -> l.split(" ")[1].equals("provision")).reduce((x, y) -> y).orElseThrow() + "\n2026-02-02T00:00:00Z backup-job ran\n");

        var r = f.live(script);

        assertThat(r.out()).as("<<item10 another appender's line is not seed-host done>>").containsPattern("plan seed-host\\s+DO");
    }

    static String md5(String s) {
        try {
            var d = java.security.MessageDigest.getInstance("MD5").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var sb = new StringBuilder();

            for (var b : d) {
                sb.append(String.format("%02x", b));
            }

            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
