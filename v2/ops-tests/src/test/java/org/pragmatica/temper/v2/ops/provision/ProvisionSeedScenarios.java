package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;


/// The seed-host call of the provisioner and what makes it run again, each one a method over a script path so the mutants of
/// `ProvisionMutantTest` run the same assertion. The fake seed-host records its argv and its environment outside the root (`seed-argv.log`, `seed-env.log`).
final class ProvisionSeedScenarios {
    private ProvisionSeedScenarios() {}

    private static String seedArgv(ProvisionFixture f, String tip, String through) throws Exception {
        return "apply --tip " + tip + " --src " + f.src + " --terra-tar /srv/temper/incoming/" + TerraFixture.name(TerraFixture.PIN) + " --release-record /srv/temper/incoming/RELEASE-RECORD" + through + " --root " + f.root + " --tools " + f.tools
               + " --seam-anchor " + f.work + " --seam-uid " + ProvisionFixture.uid();
    }

    // ---- C-SH-PLAN 3, 5, 13, 15: the argv ---------------------------------------------------------------------------

    static void seedHostGetsTheFixedArgv(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var tip = f.tip();
        var r = f.live(script);

        // the argv and the environment are read BEFORE the exit code: a seed-host that is given a wrong argv may also fail the run later (the ledger line it wrote), and the
        // assertion that names the argv must be the one that fires.
        var argv = Files.readAllLines(work.resolve("seed-argv.log"));

        assertThat(argv).as("<<seedArgv one apply>>").hasSize(1);
        assertThat(argv.get(0)).as("<<seedArgv exact argv>>").isEqualTo(seedArgv(f, tip, ""));
        assertThat(Files.readString(work.resolve("seed-env.log")).strip()).as("<<seedArgv the environment carries no PROVISION_ROOT>>").isEqualTo("PROVISION_ROOT=unset");
        assertThat(r.rc()).as("<<RUN-CRASH seedArgv rc>> %s", r.out()).isZero();
    }

    static void throughAndMoveArePassedAsGiven(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var tip = f.tip();
        var r = f.provision(script, "--live", "--through", "S2", "--move");

        assertThat(r.rc()).as("<<RUN-CRASH through rc>> %s", r.out()).isZero();
        assertThat(Files.readAllLines(work.resolve("seed-argv.log"))).as("<<through argv>>").containsExactly(seedArgv(f, tip, " --through S2 --move"));
    }

    /// a provisioner run reaches the frozen Terra rows: seed-host is given the commit's checkout, the tar named by the COMMIT's pin and the release record (so seed-host's w21 and w22 run)
    static void theTerraTarIsNamedByTheCommitsPinNotTheHosts(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        java.nio.file.Files.writeString(f.src.resolve("v2/ci/terra-pin"), TerraFixture.OTHER_PIN + "\n");
        f.srcGit("add", "-A");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "pin bump");

        var r = f.live(script);

        assertThat(r.rc()).as("<<terra pin rc>> %s", r.out()).isZero();
        assertThat(Files.readAllLines(work.resolve("seed-argv.log")).get(0)).contains(" --src " + f.src + " --terra-tar /srv/temper/incoming/" + TerraFixture.name(TerraFixture.OTHER_PIN)
                                                                                      + " --release-record /srv/temper/incoming/RELEASE-RECORD");
    }

    static void aCommitWithoutAPinIsRefusedBeforeAnyWrite(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.srcGit("rm", "-q", "v2/ci/terra-pin");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "no pin");

        var r = f.live(script);

        assertThat(r.rc()).as("<<no pin rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).containsPattern("plan seed-host +REFUSE commit file v2/ci/terra-pin");
        assertThat(Files.exists(work.resolve("seed-argv.log"))).as("<<no pin: seed-host not called>>").isFalse();
    }

    static void aThroughThatIsNotAStageNameIsAUsageError(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.provision(script, "--live", "--through", "--root");

        assertThat(r.rc()).as("<<through usage rc>> %s", r.out()).isEqualTo(2);
        assertThat(Files.exists(work.resolve("seed-argv.log"))).as("<<through usage seed-host not called>>").isFalse();
    }

    // ---- C-SH-PLAN 4: the skip test ---------------------------------------------------------------------------------

    private static int seedCalls(ProvisionFixture f) throws IOException {
        return (int) f.traceText().lines().filter(l -> l.equals("seed-host apply")).count();
    }

    private static String[] lastProvisionLine(ProvisionFixture f) throws IOException {
        return Files.readAllLines(f.root.resolve("etc/temper/ledger")).stream().map(l -> l.split(" ")).filter(l -> l[1].equals("provision")).reduce((x, y) -> y).orElseThrow();
    }

    private static String[] lastSeedHostLine(ProvisionFixture f) throws IOException {
        return Files.readAllLines(f.root.resolve("etc/temper/ledger")).stream().map(l -> l.split(" ")).filter(l -> l[1].equals("seed-host")).reduce((x, y) -> y).orElseThrow();
    }

    /// The last seed-host line carries another hash than this run's inputs: apply runs again.
    static void seedHostRunsAgainWhenTheLastLinesHashDiffers(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedHash setup>>").isZero();

        var p = lastSeedHostLine(f);
        var ledger = f.root.resolve("etc/temper/ledger");

        Files.writeString(ledger, Files.readString(ledger) + "2026-02-02T00:00:00Z seed-host " + "f".repeat(32) + " " + p[3] + " " + p[4] + " " + p[5] + "\n");

        var r = f.live(script);

        assertThat(r.out()).as("<<seedHash another hash runs apply>>").containsPattern("plan seed-host\\s+DO");
        assertThat(seedCalls(f)).as("<<seedHash apply ran again>>").isEqualTo(2);
    }

    /// Only the LAST seed-host line counts: an older one with another hash does not force an apply when the last one carries this run's.
    static void onlyTheLastSeedHostLineCounts(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedLast setup>>").isZero();

        var p = lastSeedHostLine(f);
        var ledger = f.root.resolve("etc/temper/ledger");
        var lines = Files.readAllLines(ledger);

        lines.add(0, "2026-01-01T00:00:00Z seed-host " + "e".repeat(p[2].length()) + " " + p[3] + " " + p[4] + " " + p[5]);
        Files.write(ledger, lines);

        var r = f.live(script);

        assertThat(r.out()).as("<<seedLast the last line decides>>").containsPattern("plan seed-host\\s+SKIP");
        assertThat(seedCalls(f)).as("<<seedLast apply not run again>>").isEqualTo(1);
    }

    /// [guess: an unseed after the last seed-host line means the rows are gone, so apply runs again; the brief's rule reads seed-host lines only.]
    static void anUnseedAfterTheLastSeedHostLineRunsApplyAgain(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedUnseed setup>>").isZero();

        var p = lastSeedHostLine(f);
        var ledger = f.root.resolve("etc/temper/ledger");

        Files.writeString(ledger, Files.readString(ledger) + "2026-02-02T00:00:00Z unseed " + p[2] + " " + p[3] + " " + p[4] + " " + p[5] + "\n");

        var r = f.live(script);

        assertThat(r.out()).as("<<seedUnseed apply runs after an unseed>>").containsPattern("plan seed-host\\s+DO");
        assertThat(seedCalls(f)).as("<<seedUnseed apply ran again>>").isEqualTo(2);
    }

    // ---- C-SH-PLAN 6: one writer of the user slice cap ----------------------------------------------------------------

    static void theProvisionerNeverWritesTheUserSlice(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        var r = f.live(script);

        assertThat(r.rc()).as("<<RUN-CRASH userSlice rc>> %s", r.out()).isZero();
        var uid = Files.readString(f.root.resolve("etc/passwd")).lines().filter(l -> l.startsWith("temper:")).findFirst().orElseThrow().split(":")[2];

        assertThat(Files.exists(f.root.resolve("etc/systemd/system/user-" + uid + ".slice.d"))).as("<<userSlice the provisioner never writes user-<T>.slice.d>>").isFalse();
        assertThat(f.filesHolding("MemoryMax=infinity")).as("<<userSlice no MemoryMax=infinity anywhere>>").isEmpty();
        assertThat(f.traceText()).as("<<userSlice no daemon-reload for a slice the provisioner does not write>>").doesNotContain("systemctl daemon-reload");
    }

    // ---- C-V276-R1 3: the stage set is part of the skip key -----------------------------------------------------------------------------------------

    /// q2: a bare rerun after `--through S2` is another stage set: seed-host runs again.
    static void aBareRerunAfterThroughRunsApplyAgain(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.provision(script, "--live", "--through", "S2").rc()).as("<<RUN-CRASH stageThrough setup>>").isZero();

        var r = f.live(script);

        assertThat(r.out()).as("<<stageThrough bare after through plans DO>>").containsPattern("plan seed-host\\s+DO");
        assertThat(seedCalls(f)).as("<<stageThrough apply ran again>>").isEqualTo(2);
    }

    /// q3: `--move` after a plain run is another stage set.
    static void aMoveAfterAPlainRunRunsApplyAgain(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH stageMove setup>>").isZero();

        var r = f.provision(script, "--live", "--move");

        assertThat(r.out()).as("<<stageMove move after plain plans DO>>").containsPattern("plan seed-host\\s+DO");
        assertThat(seedCalls(f)).as("<<stageMove apply ran again>>").isEqualTo(2);
    }

    /// One byte of docker-root: it is one of seed-host's inputs.
    static void aChangedDockerRootRunsApplyAgainOnce(Path script, Path work) throws Exception {
        aChangedInputRunsApplyAgainOnce(script, work, "ops/v2/provision/docker-root", "# one more byte\n", "stageDockerRoot");
    }

    /// Terms from which `temper-terms derive q` answers another value (the stand-in's derived value is the terms' length).
    static void changedTermsRunApplyAgainOnce(Path script, Path work) throws Exception {
        aChangedInputRunsApplyAgainOnce(script, work, "ops/v2/provision/terms/" + ProvisionFixture.HOST + ".toml", "# a larger q\n", "stageTerms");
    }

    private static void aChangedInputRunsApplyAgainOnce(Path script, Path work, String relative, String appended, String label) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH %s setup>>", label).isZero();
        ProvisionScenarios.appendAndCommit(f, relative, appended);

        var changed = f.live(script);

        assertThat(changed.out()).as("<<%s changed input plans DO>>", label).containsPattern("plan seed-host\\s+DO");
        assertThat(changed.rc()).as("<<RUN-CRASH %s changed rc>> %s", label, changed.out()).isZero();

        var again = f.live(script);

        assertThat(again.out()).as("<<%s unchanged rerun plans SKIP>>", label).containsPattern("plan seed-host\\s+SKIP");
        assertThat(seedCalls(f)).as("<<%s apply ran once more, not twice>>", label).isEqualTo(2);
    }

    // ---- a host provisioned before: old files, old ledger ---------------------------------------------------------

    /// The host was provisioned from a commit that still installed the gate tree, holds its files, accounts and lists, and its ledger lines carry other third
    /// and fifth fields. Dry and live pass, seed-host runs once more, and the leftovers are left alone.
    static void anOldShapeHostPassesAndItsLeftoversStay(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        Files.createDirectories(f.src.resolve("ops/v2/gate"));
        Files.writeString(f.src.resolve("ops/v2/gate/temper-gate"), "#!/usr/bin/python3 -IS\n# old\n");
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "old tree");
        assertThat(f.live(script).rc()).as("<<RUN-CRASH oldShape setup>>").isZero();
        f.srcGit("rm", "-rq", "ops/v2/gate");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "new tree");

        var leftovers = List.of("etc/temper/host-gates.rows", "etc/temper/admins", "etc/temper/exceptions", "etc/sudoers.d/temper-gate", "etc/cron.allow", "etc/at.allow");

        for (var rel : leftovers) {
            f.plant(rel, "left over: " + rel + "\n");
        }

        f.appendPasswd("tpc:x:1002:1002:temper drift scratch (provisioned):/nonexistent:/usr/sbin/nologin");
        f.appendShadow("tpc:!:19000:0:99999:7:::");
        f.plant("etc/temper/provisioned", Files.readString(f.root.resolve("etc/temper/provisioned")) + "tpc 1002\n");

        var ledger = f.root.resolve("etc/temper/ledger");
        var old = Files.readAllLines(ledger).stream().map(l -> l.split(" ")).map(l -> String.join(" ", l[0], l[1], "a".repeat(32), l[3], "b".repeat(32), l[5])).toList();

        Files.write(ledger, old);

        var before = f.snapshot();
        var dry = f.dry(script);

        assertThat(dry.rc()).as("<<oldShape dry rc>> %s", dry.out()).isZero();
        assertThat(f.snapshot()).as("<<oldShape dry writes nothing>>").isEqualTo(before);

        var live = f.live(script);

        assertThat(live.out()).as("<<oldShape old third field does not match>>").containsPattern("plan seed-host\\s+DO");
        assertThat(live.rc()).as("<<oldShape live rc>> %s", live.out()).isZero();

        for (var rel : leftovers) {
            assertThat(Files.readString(f.root.resolve(rel))).as("<<oldShape %s left alone>>", rel).isEqualTo("left over: " + rel + "\n");
        }

        assertThat(Files.readString(f.root.resolve("etc/passwd"))).as("<<oldShape tpc left alone>>").contains("tpc:x:1002:");
        assertThat(Files.readAllLines(ledger)).as("<<oldShape old lines are kept>>").startsWith(old.toArray(String[]::new));

        var again = f.live(script);

        assertThat(again.out()).as("<<oldShape rerun skips>>").containsPattern("plan seed-host\\s+SKIP");
        assertThat(seedCalls(f)).as("<<oldShape apply ran once more>>").isEqualTo(2);
    }

    /// The control: the same stage set again is a SKIP (apply is idempotent, so an unchanged rerun is free).
    static void theSameStageSetAgainIsSkipped(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.provision(script, "--live", "--through", "S2", "--move").rc()).as("<<RUN-CRASH stageSame setup>>").isZero();

        var r = f.provision(script, "--live", "--through", "S2", "--move");

        assertThat(r.out()).as("<<stageSame the same set plans SKIP>>").containsPattern("plan seed-host\\s+SKIP");
        assertThat(seedCalls(f)).as("<<stageSame apply not run again>>").isEqualTo(1);
    }

    /// #381: the commit's seed-host differs from the one that made the last apply (a changed row: a unit, a drop-in): apply runs again though the terms did not change.
    static void aChangedSeedHostRunsApplyAgainOnUnchangedTerms(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedBytes setup>>").isZero();

        // a new commit whose seed-host differs by one comment line: same terms, same stage set, other seed-host bytes
        var seed = f.src.resolve("ops/v2/provision/seed-host");

        Files.writeString(seed, Files.readString(seed) + "# a changed row\n");
        f.srcGit("add", "ops/v2/provision/seed-host");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "seed-host changes");

        var r = f.live(script);

        assertThat(r.out()).as("<<seedBytes another seed-host md5 plans DO>>").containsPattern("plan seed-host\\s+DO");
        assertThat(seedCalls(f)).as("<<seedBytes apply ran again>>").isEqualTo(2);
    }
}
