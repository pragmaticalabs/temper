package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;


/// The seed-host call and the S3 check of the provisioner (C-SH-PLAN 2-6, 13, 15, 17), each one a method over a script path so the mutants of
/// `ProvisionMutantTest` run the same assertion. The fake seed-host records its argv and its environment outside the root (`seed-argv.log`, `seed-env.log`);
/// the S3 reader stand-in records how it was called in `s3-called.log`.
final class ProvisionSeedScenarios {
    /// A drift-read whose `s3` mode refuses (82) when group temper has a member other than temper, and ends `@RC@` otherwise.
    private static final String READER = """
            #!/usr/bin/python3 -IS
            import os, sys
            root = os.environ["DRIFT_ROOT"]
            with open(os.path.join(os.path.dirname(root), "s3-called.log"), "a") as log:
                log.write("%s DRIFT_ROOT=%s DRIFT_BIN=%s\\n" % (" ".join(sys.argv[1:]), root, os.environ.get("DRIFT_BIN")))
            if sys.argv[1:] != ["s3"]:
                sys.exit(83)
            try:
                groups = open(os.path.join(root, "etc/group")).read().splitlines()
            except FileNotFoundError:
                groups = []
            for line in groups:
                f = line.split(":")
                if f[0] == "temper" and [m for m in f[3].split(",") if m and m != "temper"]:
                    print("red: group temper has another member: " + f[3])
                    sys.exit(82)
            sys.exit(@RC@)
            """;

    private ProvisionSeedScenarios() {}

    static String reader(int rc) {
        return READER.replace("@RC@", Integer.toString(rc));
    }

    private static String seedArgv(ProvisionFixture f, String tip, String through) throws Exception {
        var rows = Files.readString(f.src.resolve("ops/v2/gate/rows/host-gates.rows"));

        return "apply --tip " + tip + " --rev " + ProvisionScenarios.md5(rows) + " --q0 " + ProvisionFixture.Q0 + through + " --root " + f.root + " --tools " + f.tools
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

    static void aThroughThatIsNotAStageNameIsAUsageError(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.provision(script, "--live", "--through", "--root");

        assertThat(r.rc()).as("<<through usage rc>> %s", r.out()).isEqualTo(2);
        assertThat(Files.exists(work.resolve("seed-argv.log"))).as("<<through usage seed-host not called>>").isFalse();
    }

    // ---- C-SH-PLAN 4: the skip test ---------------------------------------------------------------------------------

    private static String[] firstProvisionLine(ProvisionFixture f) throws IOException {
        return Files.readString(f.root.resolve("etc/temper/ledger")).lines().filter(l -> l.split(" ")[1].equals("provision")).findFirst().orElseThrow().split(" ");
    }

    private static int seedCalls(ProvisionFixture f) throws IOException {
        return (int) f.traceText().lines().filter(l -> l.equals("seed-host apply")).count();
    }

    /// The last seed-host line carries other terms than the installed ones (a new Q): apply runs again, so the new Q reaches temper.slice.
    static void seedHostRunsAgainWhenTheLastLinesTermsDiffer(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedTerms setup>>").isZero();

        var p = firstProvisionLine(f);
        var ledger = f.root.resolve("etc/temper/ledger");

        Files.writeString(ledger, Files.readString(ledger) + "2026-02-02T00:00:00Z seed-host " + p[2] + " " + "f".repeat(32) + " " + p[4] + " " + p[5] + "\n");

        var r = f.live(script);

        assertThat(r.out()).as("<<seedTerms other terms md5 runs apply>>").containsPattern("plan seed-host\\s+DO");
        assertThat(seedCalls(f)).as("<<seedTerms apply ran again>>").isEqualTo(2);
    }

    /// Only the LAST seed-host line counts: an older one with other terms does not force an apply when the last one carries the installed terms.
    static void onlyTheLastSeedHostLineCounts(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedLast setup>>").isZero();

        var p = firstProvisionLine(f);
        var ledger = f.root.resolve("etc/temper/ledger");
        var lines = Files.readAllLines(ledger);

        lines.add(0, "2026-01-01T00:00:00Z seed-host " + p[2] + " " + "e".repeat(32) + " " + p[4] + " " + p[5]);
        Files.write(ledger, lines);

        var r = f.live(script);

        assertThat(r.out()).as("<<seedLast the last line decides>>").containsPattern("plan seed-host\\s+SKIP");
        assertThat(seedCalls(f)).as("<<seedLast apply not run again>>").isEqualTo(1);
    }

    /// [guess: an unseed after the last seed-host line means the rows are gone, so apply runs again; the brief's rule reads seed-host lines only.]
    static void anUnseedAfterTheLastSeedHostLineRunsApplyAgain(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedUnseed setup>>").isZero();

        var p = firstProvisionLine(f);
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

    // ---- C-SH-PLAN 17: S3 --------------------------------------------------------------------------------------------

    /// aether holding no privilege over temper: the provisioner proceeds (it no longer refuses on the name).
    static void anAetherThatHoldsNothingProceeds(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(0));
        f.appendPasswd("aether:x:1001:1001:v1:/home/aether:/bin/bash");

        var r = f.live(script);

        assertThat(r.rc()).as("<<aetherProceeds rc>> %s", r.out()).isZero();
        assertThat(Files.readString(work.resolve("s3-called.log")).strip()).as("<<aetherProceeds the reader ran in s3 mode on the fake root>>")
                                                                          .isEqualTo("s3 DRIFT_ROOT=" + f.root + " DRIFT_BIN=" + f.tools);
    }

    /// Another identity holds privilege over temper (a second member of group temper): refused (3), nothing written, no tool called.
    static void anotherIdentityWithPrivilegeIsRefusedBeforeAnyWrite(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(0));
        f.appendPasswd("aether:x:1001:1001:v1:/home/aether:/bin/bash");
        f.plant("etc/group", "temper:x:1099:aether\n");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<s3Refused rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<s3Refused names S3>>").contains("REFUSED").contains("S3");
        assertThat(f.snapshot()).as("<<s3Refused root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<s3Refused no tool called>>").isEmpty();
    }

    /// The control of the refusal: the same reader and the same group with no other member passes.
    static void aGroupTemperWithNoOtherMemberPasses(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(0));
        f.plant("etc/group", "temper:x:1099:\n");

        var r = f.live(script);

        assertThat(r.rc()).as("<<s3Control rc>> %s", r.out()).isZero();
    }

    /// 83 (a source unread) is never green.
    static void anUnreadReaderIsRefused(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(83));

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<s3Unread rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<s3Unread root unchanged>>").isEqualTo(before);
    }

    /// The reader is the source of the tip COMMIT: an uncommitted working-tree copy that would pass does not stand in for it.
    static void theReaderIsLoadedFromTheTipCommit(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(0));
        f.plant("etc/group", "temper:x:1099:aether\n");
        Files.writeString(f.src.resolve("ops/v2/gate/lib/drift-read"), "#!/usr/bin/python3 -IS\n# a passing copy in the working tree only\n");

        var r = f.live(script);

        assertThat(r.rc()).as("<<s3Commit rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<s3Commit refused by S3>>").contains("S3");
    }

    /// A dry run reads only, and S3 is a read: it refuses a dry run too.
    static void aDryRunIsRefusedByS3Too(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(0));
        f.plant("etc/group", "temper:x:1099:aether\n");

        var r = f.dry(script);

        assertThat(r.rc()).as("<<s3Dry rc>> %s", r.out()).isEqualTo(3);
    }
}
