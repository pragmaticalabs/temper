package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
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

        return "apply --tip " + tip + " --rev " + ProvisionScenarios.md5(rows) + " --src " + f.src + " --terra-tar /srv/temper/incoming/" + TerraFixture.name(TerraFixture.PIN) + " --release-record /srv/temper/incoming/RELEASE-RECORD" + through + " --root " + f.root + " --tools " + f.tools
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

    /// The last seed-host line carries other terms than the installed ones (a new Q): apply runs again, so the new Q reaches temper.slice.
    static void seedHostRunsAgainWhenTheLastLinesTermsDiffer(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(script).rc()).as("<<RUN-CRASH seedTerms setup>>").isZero();

        var p = lastProvisionLine(f);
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

        var p = lastProvisionLine(f);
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

        var p = lastProvisionLine(f);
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

    /// a multi-row finding reaches the operator whole: the refusal text is not cut at 300 characters (rehearsal 2026-12-13: the rows after the first were lost).
    static void aLongMultiRowFindingIsShownWhole(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead("#!/usr/bin/python3 -IS\nimport sys\nfor i in range(12):\n    print('red: temper path /var/lib/temper-update/work/run-x/row-%02d is writable by uid:995 (owner, mode 755)' % i)\nsys.exit(82)\n");

        var r = f.live(script);

        assertThat(r.rc()).as("<<s3Long rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<s3Long the first and the last row are both in the refusal>>").contains("row-00").contains("row-11");
    }

    /// The reader is the source of the tip COMMIT: an uncommitted working-tree copy that would pass does not stand in for it.
    static void theReaderIsLoadedFromTheTipCommit(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(0));
        f.plant("etc/group", "temper:x:1099:aether\n");
        Files.writeString(f.src.resolve("ops/v2/gate/lib/drift-read"), "#!/usr/bin/python3 -IS\n# a passing copy in the working tree only\n");

        var r = f.live(script);

        assertThat(r.rc()).as("<<s3Commit rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<s3Commit refused by S3>>").contains("S3").doesNotContain("preflight ok");  // #307 F2: the LIB move's checkout gate refuses this dirty tree too; S3 must be the refuser
    }

    /// A dry run reads only, and S3 is a read: it refuses a dry run too.
    static void aDryRunIsRefusedByS3Too(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitDriftRead(reader(0));
        f.plant("etc/group", "temper:x:1099:aether\n");

        var r = f.dry(script);

        assertThat(r.rc()).as("<<s3Dry rc>> %s", r.out()).isEqualTo(3);
    }

    // ---- C-V276-R1 2, 4: the REAL drift-read through the provisioner (python3 -IS - s3, the production stdin and environment) --------------

    private static String adminsOf(ProvisionFixture f) throws IOException {
        return Files.readString(f.root.resolve("etc/temper/admins"));
    }

    /// F3 green arm: no sudoer, no foreign writer: the real reader answers 0 and the provisioner runs to the end.
    static void theRealReaderPassesAHostWithNoOtherIdentity(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();

        var r = f.live(script);

        assertThat(r.rc()).as("<<realS3 green rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<realS3 green preflight>>").contains("preflight ok: S3 holds");
        assertThat(Files.readString(work.resolve("getent-calls.log"))).as("<<realS3 green: the reader asked getent about a root-equivalent group, so its absence is an answer>>")
                                                                      .contains("getent group docker");
        assertThat(Files.readAllLines(work.resolve("s3-env.log"))).as("<<realS3 the reader's seams are the fake root's alone: no DRIFT_ROOT_UID reaches it>>")
                                                              .containsExactly("DRIFT_ADMINS", "DRIFT_BIN", "DRIFT_EXCEPTIONS", "DRIFT_INSTALL_WRITES", "DRIFT_ROOT");
    }

    /// F3 red arm, F2: another sudoer (neither SUDO_USER nor listed): the real reader answers 82 on a dry AND a live run, naming that principal, and nothing is written.
    static void theRealReaderRefusesASecondSudoerThatIsNotListed(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);
        f.sudoer("bob", 1002);

        var before = f.snapshot();

        for (var live : new boolean[] {false, true}) {
            var r = live ? f.live(script) : f.dry(script);

            assertThat(r.rc()).as("<<realS3 second sudoer rc live=%s>> %s", live, r.out()).isEqualTo(3);
            assertThat(Files.readString(work.resolve("sudo-calls.log"))).as("<<realS3 the reader asked sudo about bob (the fake tool found its work dir)>>").contains("sudo -l -U bob");
            assertThat(r.out()).as("<<realS3 second sudoer names bob, not the owner, live=%s>>", live).contains("S3").contains("rc 82").contains("principal bob")
                               .doesNotContain("principal owner");
            assertThat(f.snapshot()).as("<<realS3 second sudoer writes nothing live=%s>>", live).isEqualTo(before);
        }
    }

    /// F1 through the provisioner: a world-writable /etc/temper is 82 and nothing is written.
    static void aWorldWritableEtcTemperIsRefusedByTheRealReader(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.plant("etc/temper/.keep", "");
        f.chmod("etc/temper", "rwxrwxrwx");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<realS3 etc/temper 0777 rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<realS3 etc/temper 0777 verdict>>").contains("rc 82").contains("temper path /etc/temper is writable");
        assertThat(f.snapshot()).as("<<realS3 etc/temper 0777 writes nothing>>").isEqualTo(before);
    }

    /// A refused read of the admins list is never green: the list itself group/other-writable under an otherwise clean /etc/temper is a refusal, nothing written (whichever layer, the reader's own check of the list or the provisioner's fallback guard, refuses first).
    static void anAdminsListThatIsItselfWritableIsNeverGreen(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.plant("etc/temper/admins", "owner\n");
        f.chmod("etc/temper/admins", "rw-rw-rw-");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as("<<adminsWritable rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<adminsWritable verdict>>").contains("S3").contains("/etc/temper/admins");
        assertThat(f.snapshot()).as("<<adminsWritable writes nothing>>").isEqualTo(before);
    }

    /// F2: the invoking owner is the only sudoer and there is no admins file: S3 judges {SUDO_USER}, green on a dry run (nothing written) and on a live one, which
    /// writes exactly that set (root-only) in its act phase.
    static void theInvokingOwnerIsTheAdmin(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);

        var before = f.snapshot();
        var dry = f.dry(script);

        assertThat(dry.rc()).as("<<admins owner dry rc>> %s", dry.out()).isZero();
        assertThat(f.snapshot()).as("<<admins owner dry writes nothing>>").isEqualTo(before);

        var r = f.live(script);

        assertThat(r.rc()).as("<<admins owner rc>> %s", r.out()).isZero();
        assertThat(adminsOf(f)).as("<<admins owner is the list>>").isEqualTo("owner\n");
        assertThat(Files.getPosixFilePermissions(f.root.resolve("etc/temper/admins"))).as("<<admins owner root-only>>").isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThat(Files.readString(f.root.resolve("etc/temper/ledger"))).as("<<admins owner the run is recorded in the ledger>>").contains(" provision ");
    }

    /// F2: further admins come only from the explicit flag.
    static void aFurtherAdminComesOnlyFromTheFlag(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);
        f.sudoer("bob", 1002);

        var r = f.provision(script, "--live", "--admin", "bob");

        assertThat(r.rc()).as("<<admins flag rc>> %s", r.out()).isZero();
        assertThat(adminsOf(f)).as("<<admins flag list>>").isEqualTo("owner\nbob\n");
    }

    /// F2: a list that already names the owner is the owner's: kept as it is, never rewritten.
    static void anAdminsListThatNamesTheOwnerIsKept(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);
        f.sudoer("bob", 1002);
        f.plant("etc/temper/admins", "# the owner's list\nowner\nbob\n");
        f.chmod("etc/temper/admins", "rw-------");

        var r = f.live(script);

        assertThat(r.rc()).as("<<admins kept rc>> %s", r.out()).isZero();
        assertThat(adminsOf(f)).as("<<admins kept bytes>>").isEqualTo("# the owner's list\nowner\nbob\n");
    }

    // ---- C-SWITCH-R10 (2), amendments a and b: exception rows, from `--exception ACCOUNT:polkit:PATH:SHA256[:OPERATOR:REVIEWER:DATE]` or
    // `--exception ACCOUNT:group:NAME:GID` [guess: the flag], into /etc/temper/exceptions [guess: the path] -------------------------------------------------

    static final String GEO_RULE = "usr/share/polkit-1/rules.d/geo.rules";
    static final String GEO_TEXT = "polkit.addRule(function(action, subject) {\n    if (subject.user == \"geo\") { return polkit.Result.YES; }\n});\n";
    static final String GEO_ROW = "geo polkit /" + GEO_RULE + " " + sha256(GEO_TEXT);

    static String sha256(String text) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /// The owner, and a nologin service account `geo` that one polkit rule file grants.
    private static ProvisionFixture aHostWithAGrantedServiceAccount(Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);
        f.appendPasswd("geo:x:3003:3003::/nonexistent:/usr/sbin/nologin");
        f.plant(GEO_RULE, GEO_TEXT);
        return f;
    }

    private static String exceptionsOf(ProvisionFixture f) throws IOException {
        return Files.readString(f.root.resolve("etc/temper/exceptions"));
    }

    private static String[] lastProvisionLine(ProvisionFixture f) throws IOException {
        return Files.readString(f.root.resolve("etc/temper/ledger")).lines().filter(l -> l.split(" ")[1].equals("provision")).reduce((a, b) -> b).orElseThrow().split(" ");
    }

    /// Field 3 by C-SWITCH-R10c1, written apart from ledger_form.rows_digest: md5(installed rows + "\0temper-exceptions\0" + installed exceptions).
    private static String foldedRowsDigest(ProvisionFixture f) throws Exception {
        var out = new java.io.ByteArrayOutputStream();

        out.write(Files.readAllBytes(f.root.resolve("etc/temper/host-gates.rows")));
        out.write("\0temper-exceptions\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.write(Files.readAllBytes(f.root.resolve("etc/temper/exceptions")));
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("MD5").digest(out.toByteArray()));
    }

    /// Without a row the grant is red on a dry run; with the flag, S3 judges the row on a dry run (nothing written) as on a live one, which writes exactly the
    /// row, root-only, and records the run in the ledger.
    static void aPolkitExceptionFromTheFlagIsJudgedAndWritten(Path script, Path work) throws Exception {
        var f = aHostWithAGrantedServiceAccount(work);
        var before = f.snapshot();
        var none = f.dry(script);

        assertThat(none.rc()).as("<<pkx no row rc>> %s", none.out()).isEqualTo(3);
        assertThat(none.out()).as("<<pkx no row names geo>>").contains("rc 82").contains("principal geo: polkit rule /" + GEO_RULE);

        var flag = "geo:polkit:/" + GEO_RULE + ":" + sha256(GEO_TEXT);
        var dry = f.provision(script, "--exception", flag);

        assertThat(dry.rc()).as("<<pkx dry rc>> %s", dry.out()).isZero();
        assertThat(f.snapshot()).as("<<pkx dry writes nothing>>").isEqualTo(before);

        var r = f.provision(script, "--live", "--exception", flag);

        assertThat(r.rc()).as("<<pkx live rc>> %s", r.out()).isZero();
        assertThat(exceptionsOf(f)).as("<<pkx the file holds the row>>").isEqualTo(GEO_ROW + "\n");
        assertThat(Files.getPosixFilePermissions(f.root.resolve("etc/temper/exceptions"))).as("<<pkx root-only>>").isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThat(Files.readString(f.root.resolve("etc/temper/ledger"))).as("<<pkx the run that wrote it is in the ledger>>").contains(" provision ");
        assertThat(lastProvisionLine(f)[2]).as("<<pkx field 3 folds the exceptions file (C-SWITCH-R10c1)>>").isEqualTo(foldedRowsDigest(f));

        var again = f.live(script);

        assertThat(again.rc()).as("<<pkx a rerun reads the written file rc>> %s", again.out()).isZero();
        assertThat(exceptionsOf(f)).as("<<pkx kept>>").isEqualTo(GEO_ROW + "\n");
    }

    /// The provisioner refuses a row whose file does not hash to the row NOW (a dry and a live run alike), and writes nothing.
    static void aPolkitExceptionWhoseFileDoesNotHashToTheRowIsRefused(Path script, Path work) throws Exception {
        var f = aHostWithAGrantedServiceAccount(work);
        var before = f.snapshot();

        for (var row : new String[] {"geo:polkit:/" + GEO_RULE + ":" + "0".repeat(64), "geo:polkit:/usr/share/polkit-1/rules.d/gone.rules:" + sha256(GEO_TEXT),
                                     "geo:polkit:/" + GEO_RULE + ":" + "0".repeat(64) + ":siy:cto:2026-12-10"}) {
            for (var live : new boolean[] {false, true}) {
                var r = live ? f.provision(script, "--live", "--exception", row) : f.provision(script, "--exception", row);

                assertThat(r.rc()).as("<<pkx hash rc live=%s %s>> %s", live, row, r.out()).isEqualTo(3);
                assertThat(r.out()).as("<<pkx hash names the flag>>").contains("--exception " + row);
                assertThat(f.snapshot()).as("<<pkx hash writes nothing>>").isEqualTo(before);
            }
        }
    }

    static void aPolkitExceptionThatIsNotAccountPathSha256IsAUsageError(Path script, Path work) throws Exception {
        var f = aHostWithAGrantedServiceAccount(work);
        var sha = sha256(GEO_TEXT);

        for (var row : new String[] {"geo", "geo:polkit:/" + GEO_RULE, "geo:polkit:" + GEO_RULE + ":" + sha, "geo:polkit:/" + GEO_RULE + ":" + sha.toUpperCase(),
                                     "root:polkit:/" + GEO_RULE + ":" + sha, "temper:polkit:/" + GEO_RULE + ":" + sha, "Geo:polkit:/" + GEO_RULE + ":" + sha,
                                     "geo:polkit:/a b.rules:" + sha, "geo:/" + GEO_RULE + ":" + sha, "geo:sudo:/" + GEO_RULE + ":" + sha,
                                     "geo:polkit:/" + GEO_RULE + ":" + sha + ":siy:siy:2026-12-10", "geo:polkit:/" + GEO_RULE + ":" + sha + ":siy:cto",
                                     "geo:polkit:/" + GEO_RULE + ":" + sha + ":siy:cto:10-12-2026", "syslog:group:adm", "syslog:group:adm:x", "syslog:group:adm:04",
                                     "syslog:group:adm:4:siy:cto:2026-12-10", "root:group:adm:4"}) {
            var r = f.provision(script, "--exception", row);

            assertThat(r.rc()).as("<<pkx usage %s>> %s", row, r.out()).isEqualTo(2);
        }
    }

    /// A file that already holds rows is the operator's: S3 judges it and it is never rewritten (as the admins list).
    static void aPolkitExceptionFileThatHoldsRowsIsKept(Path script, Path work) throws Exception {
        var f = aHostWithAGrantedServiceAccount(work);

        f.plant("etc/temper/exceptions", "# the operator's rows\n" + GEO_ROW + "\n");
        f.chmod("etc/temper/exceptions", "rw-------");

        var r = f.live(script);

        assertThat(r.rc()).as("<<pkx kept rc>> %s", r.out()).isZero();
        assertThat(exceptionsOf(f)).as("<<pkx kept bytes>>").isEqualTo("# the operator's rows\n" + GEO_ROW + "\n");
    }

    /// amendment a: a group row exempts its one membership at its gid. The real reader is red on a nologin syslog in adm (a root-equivalent group) without
    /// the row, green with it, and the row is written; a row whose gid is not the group's is refused before any write.
    static void aGroupExceptionFromTheFlagIsJudgedAndWritten(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);
        f.appendPasswd("syslog:x:3004:3004::/nonexistent:/usr/sbin/nologin");
        Files.writeString(f.root.resolve("etc/group"), "adm:x:4:syslog\n", java.nio.file.StandardOpenOption.APPEND);

        var none = f.dry(script);

        assertThat(none.rc()).as("<<gx no row rc>> %s", none.out()).isEqualTo(3);
        assertThat(none.out()).as("<<gx no row names syslog>>").contains("principal syslog: holds group adm");

        var before = f.snapshot();
        var wrong = f.provision(script, "--live", "--exception", "syslog:group:adm:40");

        assertThat(wrong.rc()).as("<<gx gid rc>> %s", wrong.out()).isEqualTo(3);
        assertThat(wrong.out()).as("<<gx gid names the flag>>").contains("--exception syslog:group:adm:40: the group is absent or its gid is not the row's");
        assertThat(f.snapshot()).as("<<gx gid writes nothing>>").isEqualTo(before);

        var r = f.provision(script, "--live", "--exception", "syslog:group:adm:4");

        assertThat(r.rc()).as("<<gx live rc>> %s", r.out()).isZero();
        assertThat(exceptionsOf(f)).as("<<gx the file holds the row>>").isEqualTo("syslog group adm 4\n");
    }

    /// amendment b: an attested row covers a rule file the reader cannot read whole (pinned by its sha256), and the run prints it as operator-attested.
    static void anAttestedPolkitExceptionCoversAnUnreadFileAndIsPrintedApart(Path script, Path work) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var text = "polkit.addRule(function(action, subject) {\n    var ok = subject.user == \"geo\";\n    if (ok) return 'yes';\n});\n";

        f.commitRealDriftRead();
        f.sudoer("owner", 1001);
        f.appendPasswd("geo:x:3003:3003::/nonexistent:/usr/sbin/nologin");
        f.plant(GEO_RULE, text);

        var unattested = f.provision(script, "--exception", "geo:polkit:/" + GEO_RULE + ":" + sha256(text));

        assertThat(unattested.rc()).as("<<ax unattested rc>> %s", unattested.out()).isEqualTo(3);
        assertThat(unattested.out()).as("<<ax unattested is unread>>").contains("rc 83").contains(GEO_RULE);

        var r = f.provision(script, "--live", "--exception", "geo:polkit:/" + GEO_RULE + ":" + sha256(text) + ":siy:cto:2026-12-10");

        assertThat(r.rc()).as("<<ax live rc>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<ax census>>").contains("S3 operator-attested: geo polkit /" + GEO_RULE + " " + sha256(text) + " siy cto 2026-12-10");
        assertThat(exceptionsOf(f)).as("<<ax the file holds the row>>").isEqualTo("geo polkit /" + GEO_RULE + " " + sha256(text) + " siy cto 2026-12-10\n");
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
