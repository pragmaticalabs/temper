package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


/// `temper-install temperd` (INSTALL C4 C5 C6) against a fake host: the system user temperd, the temper2-pg container, temperd.service, its start.
/// Each invariant of the plan section 3 has a test whose failure input must REFUSE or fail.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class TemperdInstallTest {
    @TempDir
    Path work;

    private InstallFixture fx() throws Exception {
        return InstallFixture.forTemperd(work);
    }

    private static void assertNothingMutated(String trace) {
        for (var m : InstallFixture.MUTATING) {
            assertThat(trace).as("no %s", m).doesNotContain(m);
        }
    }

    private static int at(String trace, String needle) {
        var i = trace.indexOf(needle);

        assertThat(i).as("trace holds %s", needle).isGreaterThanOrEqualTo(0);

        return i;
    }

    @Test
    void freshLiveRunActsInTheDeclaredOrderAndWritesTheUnitFiles() throws Exception {
        var fx = fx();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("DONE temperd");

        var t = fx.traceText();

        assertThat(at(t, "useradd")).isLessThan(at(t, "docker volume create"));
        assertThat(at(t, "docker volume create")).isLessThan(at(t, "docker run"));
        assertThat(at(t, "docker run")).isLessThan(at(t, "daemon-reload"));
        assertThat(at(t, "daemon-reload")).isLessThan(at(t, "enable --now temperd.service"));
        assertThat(at(t, "enable --now temperd.service")).isLessThan(at(t, "curl"));
        assertThat(fx.file("etc/passwd")).contains("temperd:x:");
        assertThat(fx.file("etc/temper/provisioned")).matches("(?s)temperd [0-9]+\n");
        assertThat(fx.file(InstallFixture.UNIT)).contains("[Service]");
        assertThat(fx.file(InstallFixture.IPFILTER)).contains("IPAddressAllow=" + InstallFixture.PG_IP);
        assertThat(t).contains("-p 127.0.0.1:55442:5432", "--cgroup-parent=system.slice", "--memory=2147483648", "--oom-score-adj=-900",
                               "--label org.pragmatica.temper=v2", "POSTGRES_PASSWORD_FILE", InstallFixture.IMAGE);
        assertThat(t).contains("journalctl");
    }

    // lane-keys-a's temperd.env connects as user temper to database temper (jdbc:postgresql://127.0.0.1:55442/temper?user=temper): the container must create both.
    @Test
    void theContainerCreatesTheDatabaseUserAndDatabaseTheJdbcUrlNames() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();

        var t = fx.traceText();

        assertThat(t).contains("-e POSTGRES_USER=temper -e POSTGRES_DB=temper -e POSTGRES_PASSWORD_FILE=/run/secrets/pw", "pg_isready -q -U temper");
        assertThat(t).doesNotContain("-U postgres");
    }

    @Test
    void dryRunWritesNothing() throws Exception {
        var fx = fx();
        var before = fx.hostSnapshot();
        var r = fx.temperd(false);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("DRY").contains("DO");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    @Test
    void secondRunSkipsEveryStepAndChangesNothing() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();

        var before = fx.hostSnapshot();
        var mark = fx.traceText().length();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).doesNotContain(" DO ");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText().substring(mark));
    }

    // I1: temper2-pg is a NEW container on a NEW volume; no step names v1's temper-pg.
    @Test
    void v1PgIsNeverNamedStoppedOrMounted() throws Exception {
        var fx = fx();

        fx.addVolume("temper-pg", "");
        fx.addContainer("temper-pg", "postgres:16", "temper-pg", "", true);

        var v1 = List.of("state/vol.temper-pg", "state/ct.temper-pg.image", "state/ct.temper-pg.running");
        var before = fx.hostSnapshot();

        assertThat(fx.temperd(false).rc()).isZero();
        assertThat(fx.temperd(true).rc()).isZero();

        var lines = fx.traceText().lines().filter(l -> l.startsWith("docker ")).toList();

        assertThat(lines).isNotEmpty().noneMatch(l -> l.contains("temper-pg"));

        for (var f : v1) {
            assertThat(fx.hostSnapshot().get(work.relativize(work.resolve(f)).toString())).isEqualTo(before.get(f));
        }
    }

    @Test
    void aTemper2PgVolumeWithoutTheV2LabelIsRefusedBeforeAnyWrite() throws Exception {
        var fx = fx();

        fx.addVolume("temper2-pg", "");

        var before = fx.hostSnapshot();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("REFUSE").contains("temper2-pg");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    @Test
    void aTemper2PgContainerMountingAnotherVolumeIsRefusedBeforeAnyWrite() throws Exception {
        var fx = fx();

        fx.addVolume("temper2-pg", "v2");
        fx.addContainer("temper2-pg", InstallFixture.IMAGE, "temper-pg", "v2", true);

        var before = fx.hostSnapshot();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    // I2: no step reads or prints a key value.
    @Test
    void noKeyValueReachesOutputTraceOrAnyWrittenFile() throws Exception {
        var fx = fx();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).doesNotContain(InstallFixture.CANARY);
        assertThat(fx.traceText()).doesNotContain(InstallFixture.CANARY);

        try (Stream<Path> s = Files.walk(fx.root)) {
            for (var p : (Iterable<Path>) s::iterator) {
                if (Files.isRegularFile(p) && !p.endsWith("temperd.env") && !p.endsWith("temper2-pg.pw")) {
                    assertThat(new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.ISO_8859_1)).as(p.toString()).doesNotContain(InstallFixture.CANARY);  // bytes: the installed release zip is binary
                }
            }
        }

        assertThat(fx.file(InstallFixture.ENV_FILE)).contains(InstallFixture.CANARY);
    }

    // I3: exact owner and mode of the key files; a wrong one REFUSES before the first write.
    @Test
    void anEnvFileAtMode0644IsRefusedAndTheHostIsUntouched() throws Exception {
        var fx = fx();

        fx.setMode(InstallFixture.ENV_FILE, "rw-r--r--");

        var before = fx.hostSnapshot();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("temperd.env");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    @Test
    void aMissingOrLooseDatabasePasswordFileIsRefused() throws Exception {
        var fx = fx();

        fx.setMode(InstallFixture.PW_FILE, "rw-r-----");
        assertThat(fx.temperd(true).rc()).isEqualTo(3);
        fx.remove(InstallFixture.PW_FILE);

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("temper2-pg.pw");
        assertNothingMutated(fx.traceText());
    }

    // C-STK-R1 3 (vstkb-m2): a crashed temperd is restarted by systemd, 5 s apart, and only on failure (a clean stop stays stopped). Exactly one line each.
    @Test
    void theUnitRestartsTemperdOnFailureFiveSecondsApart() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        var lines = fx.file(InstallFixture.UNIT).lines().toList();

        assertThat(lines.stream().filter(l -> l.startsWith("Restart=")).toList()).containsExactly("Restart=on-failure");
        assertThat(lines.stream().filter(l -> l.startsWith("RestartSec=")).toList()).containsExactly("RestartSec=5");
    }

    // I4: only loopback in, and out only to localhost and temper2-pg's address; the post-check reads what systemd enforces.
    @Test
    void theUnitDeniesAllAddressesAndAllowsLocalhostAndThePgAddressOnly() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        assertThat(fx.file(InstallFixture.UNIT)).contains("IPAddressDeny=any", "IPAddressAllow=localhost", "NoNewPrivileges=yes",
                                                          "EnvironmentFile=/etc/temper/temperd.env", "ExecStart=/bin/sh /srv/temper/controller/bin/terra",
                                                          "Environment=JAVA_HOME=" + InstallFixture.JAVA_HOME);
        assertThat(fx.file(InstallFixture.IPFILTER)).isEqualTo(TemperdUnitMarkerTest.MARKER + "[Service]\nIPAddressAllow=" + InstallFixture.PG_IP + "\n");
    }

    @Test
    void aFilterSystemdDoesNotReportIsAFailureNotASuccess() throws Exception {
        var fx = fx();

        fx.showOverride("IPAddressDeny", "");

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("FAILED").contains("IPAddressDeny");
    }

    @Test
    void theRealSystemd255CaptureWithTheSlash32FormIsAccepted() throws Exception {
        var fx = fx();
        var r = fx.temperd(true);

        assertThat(Files.readString(InstallFixture.SHOW_CAPTURE)).contains("IPAddressAllow=::1/128 " + InstallFixture.PG_IP + "/32 127.0.0.0/8");
        assertThat(r.rc()).as(r.out()).isZero();
    }

    @Test
    void anExtraAllowEntryIsAFailure() throws Exception {
        assertFilterFails("IPAddressAllow", "::1/128 172.17.0.2/32 127.0.0.0/8 10.0.0.0/8", "IPAddressAllow", "expected exactly", "10.0.0.0/8");
    }

    @Test
    void aDuplicatedAllowTokenIsAFailure() throws Exception {
        assertFilterFails("IPAddressAllow", "::1/128 172.17.0.2/32 127.0.0.0/8 127.0.0.0/8", "IPAddressAllow", "expected exactly");
    }

    /// the fake docker answers `fd00::2` for the new container's address; pg_address refuses it before any post-check: `<pg>/32` is only right for IPv4, so no /128 is ever derived.
    @Test
    void aPgAddressThatIsNotIpv4IsRefused() throws Exception {
        var fx = fx();

        Files.writeString(fx.work.resolve("pg.ip"), "fd00::2");

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("not an IPv4 address");
    }

    @Test
    void aMissingLoopbackV6IsAFailure() throws Exception {
        assertFilterFails("IPAddressAllow", "172.17.0.2/32 127.0.0.0/8", "IPAddressAllow", "expected exactly");
    }

    @Test
    void anExtraDenyEntryIsAFailure() throws Exception {
        assertFilterFails("IPAddressDeny", "0.0.0.0/0 ::/0 10.0.0.0/8", "IPAddressDeny", "10.0.0.0/8");
    }

    @Test
    void aDenyWithoutTheV6DefaultIsAFailure() throws Exception {
        assertFilterFails("IPAddressDeny", "0.0.0.0/0", "IPAddressDeny", "::/0");
    }

    private void assertFilterFails(String prop, String value, String... mentions) throws Exception {
        var fx = fx();

        fx.showOverride(prop, value);

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("FAILED").contains(mentions);
    }

    @Test
    void aControllerThatNeverBecomesReadyIsAFailure() throws Exception {
        var fx = fx();

        fx.flag("curl.down");

        var r = fx.temperd(true, "--ready-timeout", "2");

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(r.out()).contains("FAILED").contains("ready");
    }

    // I5: no literal figure in a unit; the figures come only from temper-terms in LIB; no figure means no write.
    @Test
    void limitsComeFromTemperTermsAndTheUnitCarriesNoFigure() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        assertThat(fx.file(InstallFixture.UNIT)).doesNotContain("MemoryMax=").doesNotContain("Xmx").contains("ExecStartPre=");
        assertThat(fx.file(InstallFixture.LIMITS)).contains("MemoryMax=8589934592", "MemoryMin=4294967296", "JAVA_OPTS=-XX:+UseCompactObjectHeaders -Xmx6442450944",
                                                            "OOMScoreAdjust=-900", "ManagedOOMPreference=omit");
        assertThat(fx.traceText()).contains("temper-terms").doesNotContain(".temper/agent");
    }

    @Test
    void whenTemperTermsRefusesNothingIsWritten() throws Exception {
        var fx = fx();

        fx.flag("terms.fail");

        var before = fx.hostSnapshot();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    @Test
    void theScriptNeverNamesATemperOwnedTermsPath() throws Exception {
        assertThat(Files.readString(InstallFixture.SCRIPT)).doesNotContain(".temper/agent").contains("LIB + \"/terms/temper-terms\"").contains("LIB = \"/usr/local/lib/temper-v2\"");
    }

    // C-V268-R1 (b): the unit refuses to start on a mixed key generation, and the install refuses before any write when the set is not one generation.
    @Test
    void theUnitStartsTheKeysCheckAsRootBeforeTheControllerAndThePreflightRunsIt() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        assertThat(fx.file(InstallFixture.UNIT).lines().filter(l -> l.startsWith("ExecStartPre=")).toList())
                .contains("ExecStartPre=+/usr/local/lib/temper-v2/install/temper-keys check controller");
        assertThat(fx.traceText()).contains("temper-keys check controller");
    }

    @Test
    void aKeySetThatIsNotOneGenerationRefusesTheInstallBeforeAnyWrite() throws Exception {
        var fx = fx();

        fx.flag("keys.fail");

        var before = fx.hostSnapshot();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("temper-keys check controller");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    @Test
    void aUnitWithoutTheKeysCheckLineGoesRedAgainstTheUnitCheck() throws Exception {
        var original = Files.readString(InstallFixture.SCRIPT);
        var mutated = original.replace("\"ExecStartPre=+@KEYS_CHECK@\\n\"", "\"\"");

        assertThat(mutated).as("the mutation must change the script").isNotEqualTo(original);

        var mutant = Files.createDirectories(work.resolve("mutant")).resolve("temper-install");

        Files.writeString(mutant, mutated);

        var fx = InstallFixture.forTemperd(Files.createDirectories(work.resolve("host")));

        assertThat(fx.temperd(mutant, true).rc()).isZero();
        assertThat(fx.file(InstallFixture.UNIT).lines().filter(l -> l.startsWith("ExecStartPre=")).toList())
                .doesNotContain("ExecStartPre=+/usr/local/lib/temper-v2/install/temper-keys check controller");
    }

    // C-V268-R1 F2 (ii), fail-closed: the generation of keys.gen against the one temper2-pg's role password was set at. Non-secret facts only.
    @Test
    void aFreshPgdataIsInitialisedAndTheGenerationRecorded() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        assertThat(fx.file(InstallFixture.PG_GEN_FILE)).isEqualTo(InstallFixture.GEN1 + "\n");
    }

    @Test
    void theSameGenerationStartsAStoppedContainer() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        fx.stopContainer("temper2-pg");

        var mark = fx.traceText().length();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(fx.traceText().substring(mark)).contains("docker start temper2-pg");
    }

    @Test
    void aNewGenerationWithOldPgdataRefusesAndNamesTheAlterRoleStep() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        Rotation.assertRefused(fx);
    }

    @Test
    void anInterruptedKeySwitchRefusesTheInstall() throws Exception {
        var fx = fx();

        fx.plant(InstallFixture.GEN_FILE, "switching controller " + InstallFixture.GEN2 + "\n");

        var before = fx.hostSnapshot();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("keys.gen");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    @Test
    void theRecordAdvancesOnlyThroughPgRecordAndTheControllerThenStarts() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        fx.plant(InstallFixture.GEN_FILE, "complete controller " + InstallFixture.GEN2 + "\n");
        assertThat(fx.temperd(true).rc()).isEqualTo(3);

        var before = fx.hostSnapshot();

        assertThat(fx.pgRecord(false).rc()).isZero();
        assertThat(fx.hostSnapshot()).as("dry run writes nothing").isEqualTo(before);
        assertThat(fx.pgRecord(true).rc()).isZero();
        assertThat(fx.file(InstallFixture.PG_GEN_FILE)).isEqualTo(InstallFixture.GEN2 + "\n");

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
    }

    @Test
    void aMutantThatDropsTheGenerationCompareGoesRed() throws Exception {
        var original = Files.readString(InstallFixture.SCRIPT);
        var mutated = original.replace("if rec != ctx.gen:", "if False:");

        assertThat(mutated).as("the mutation must change the script").isNotEqualTo(original);

        var mutant = Files.createDirectories(work.resolve("mutant")).resolve("temper-install");

        Files.writeString(mutant, mutated);

        var fx = InstallFixture.forTemperd(Files.createDirectories(work.resolve("host")));

        assertThat(fx.temperd(mutant, true).rc()).isZero();
        assertThatThrownBy(() -> Rotation.assertRefused(fx, mutant)).isInstanceOf(AssertionError.class);
    }

    // I10: temper2-pg's port is free before create and is never 55432 or 55433.
    @Test
    void thePortsOfV1sDatabasesAreRefused() throws Exception {
        for (var port : List.of("55432", "55433")) {
            var fx = InstallFixture.forTemperd(Files.createTempDirectory(work, "p"));

            fx.plant(InstallFixture.NAMES_FILE, "user temper\ndb temper\nport " + port + "\n");

            var r = fx.temperd(true);

            assertThat(r.rc()).as(r.out()).isEqualTo(3);
            assertNothingMutated(fx.traceText());
        }
    }

    // C-INSTALL-TUNNEL (2): ONE source of the names. Either side changed alone must show: the argv follows the file, and a file that cannot be read refuses.
    // C-STK-R1 2: root-io's pg rows take user, db and port from the SAME file (one member each), so the table follows it too; the file is in temper-keys'
    // one form (no comment line: root-io and temper-keys read that form only).
    @Test
    void theDockerArgvFollowsTheNamesFile() throws Exception {
        var fx = fx();

        fx.plant(InstallFixture.NAMES_FILE, "user app_u\ndb app_db\nport 55500\n");

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(fx.traceText()).contains("-p 127.0.0.1:55500:5432", "-e POSTGRES_USER=app_u -e POSTGRES_DB=app_db", "pg_isready -q -U app_u -d app_db")
                                  .doesNotContain("POSTGRES_USER=temper", "55442");
    }

    @Test
    void aNamesFileThatIsMissingOrUnreadableRefusesBeforeAnyWrite() throws Exception {
        var fx = fx();
        var before = fx.hostSnapshot();

        for (var bad : List.of("user temper\ndb temper\n", "user temper\ndb temper\nport 55442\nextra 1\n", "user Temper\ndb temper\nport 55442\n",
                               "user temper\ndb temper\nport 80\n", "user temper\nuser temper\ndb temper\nport 55442\n")) {
            fx.plant(InstallFixture.NAMES_FILE, bad);

            var r = fx.temperd(true);

            assertThat(r.rc()).as(bad + r.out()).isEqualTo(3);
            assertThat(r.out()).contains("temper2-pg.names");
        }

        fx.remove(InstallFixture.NAMES_FILE);
        assertThat(fx.temperd(true).rc()).isEqualTo(3);
        assertNothingMutated(fx.traceText());
        assertThat(fx.hostSnapshot().keySet()).containsAll(before.keySet().stream().filter(k -> !k.endsWith("temper2-pg.names")).toList());
    }

    @Test
    void thePortIsPublishedOnLoopbackOnly() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();

        var run = fx.traceText().lines().filter(l -> l.startsWith("docker run")).findFirst().orElseThrow();
        var publishes = java.util.regex.Pattern.compile(" (?:-p|--publish)(?: |=)(\\S+)").matcher(run).results().map(m -> m.group(1)).toList();

        assertThat(publishes).isNotEmpty().allMatch(v -> v.startsWith("127.0.0.1:"));
    }

    @Test
    void aPortAnotherProcessHoldsIsRefusedBeforeAnyWrite() throws Exception {
        var fx = fx();

        fx.listen(55442);

        var before = fx.hostSnapshot();
        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("55442");
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        assertNothingMutated(fx.traceText());
    }

    // C-STK-R1 1: the image is root-io's pinned digest, never the caller's choice: any --pg-image, even the pinned one, is a usage error.
    @Test
    void anImageArgumentIsRefusedAsUsage() throws Exception {
        var fx = fx();
        var r = fx.raw("temperd", "--tip", InstallFixture.TIP, "--pg-image", InstallFixture.IMAGE, "--java-home", InstallFixture.JAVA_HOME, "--root", fx.root.toString(), "--tools",
                       fx.tools.toString(), "--seam-anchor", fx.work.toString(), "--seam-uid", InstallFixture.uid());

        assertThat(r.rc()).as(r.out()).isEqualTo(2);
        assertThat(r.out()).as("<<the refusal is the image argument, not a missing --tip>>").contains("unrecognized arguments: --pg-image");
    }

    @Test
    void aTemperdUidThatIsNotOursIsRefused() throws Exception {
        var fx = fx();

        fx.plant("etc/passwd", fx.file("etc/passwd") + "temperd:x:1500:1500::/home/temperd:/bin/bash\n");

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("temperd");
        assertNothingMutated(fx.traceText());
    }

    // G4 (C-INSTALL-PLAN G4, C-SOAK-1 1): a job as uid temper must not read the admin key or temperd's environ. Process uid is the enforcer:
    // temperd runs as its own user, its env file is root-only, so uid temper has neither the file (EACCES) nor /proc/<pid>/environ (owner-only).
    @Test
    void temperdRunsAsItsOwnUserSoAJobAsTemperCannotReadItsKeyOrEnviron() throws Exception {
        var fx = fx();

        assertThat(fx.temperd(true).rc()).isZero();
        G4.assertHolds(fx);
    }

    @Test
    void aUnitThatRunsAsTemperGoesRedAgainstTheG4Check() throws Exception {
        var original = Files.readString(InstallFixture.SCRIPT);
        var mutated = original.replace("User=temperd", "User=temper");

        assertThat(mutated).as("the mutation must change the script").isNotEqualTo(original);

        var mutant = Files.createDirectories(work.resolve("mutant")).resolve("temper-install");

        Files.writeString(mutant, mutated);

        var fx = InstallFixture.forTemperd(Files.createDirectories(work.resolve("host")));

        assertThat(fx.temperd(mutant, true).rc()).as("the post-check refuses it too").isEqualTo(4);
        assertThatThrownBy(() -> G4.assertHolds(fx)).isInstanceOf(AssertionError.class);
    }

    /// After a rotation (keys.gen moved to a new generation) the install against the old pgdata must refuse before any write.
    static final class Rotation {
        static void assertRefused(InstallFixture fx) throws Exception {
            assertRefused(fx, InstallFixture.SCRIPT);
        }

        static void assertRefused(InstallFixture fx, Path script) throws Exception {
            fx.plant(InstallFixture.GEN_FILE, "complete controller " + InstallFixture.GEN2 + "\n");

            var before = fx.hostSnapshot();
            var mark = fx.traceText().length();
            var r = fx.temperd(script, true);

            assertThat(r.rc()).as(r.out()).isEqualTo(3);
            assertThat(r.out()).contains("ALTER ROLE");
            assertThat(fx.hostSnapshot()).isEqualTo(before);
            assertNothingMutated(fx.traceText().substring(mark));
        }
    }

    /// What makes the EACCES true, asserted on the files a job would meet: the unit's user is temperd, which is not temper; the env file is
    /// exactly 0600 and owned by the trusted (root) uid; uid temperd differs from uid temper.
    static final class G4 {
        static void assertHolds(InstallFixture fx) throws Exception {
            var unit = fx.file(InstallFixture.UNIT);

            assertThat(unit).containsPattern(Pattern.compile("(?m)^User=temperd$")).doesNotContainPattern(Pattern.compile("(?m)^User=temper$"));
            assertThat(unit).contains("EnvironmentFile=/etc/temper/temperd.env");

            var perms = java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.root.resolve(InstallFixture.ENV_FILE)));

            assertThat(perms).as("env file is root-only: no group or other bit").isEqualTo("rw-------");
            assertThat(Files.getOwner(fx.root.resolve(InstallFixture.ENV_FILE)).getName()).isEqualTo(Files.getOwner(fx.root.resolve("etc/passwd")).getName());

            var uids = fx.file("etc/passwd").lines().map(l -> l.split(":")).filter(f -> f[0].equals("temper") || f[0].equals("temperd")).map(f -> f[0] + "=" + f[2]).toList();

            assertThat(uids).hasSize(2);
            assertThat(uids.get(0).split("=")[1]).isNotEqualTo(uids.get(1).split("=")[1]);
        }
    }
}
