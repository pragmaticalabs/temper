package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// `ops/bb/install-bb-fields.sh` run for real. `BB_INSTALL_SSH` is a shim that logs its argv and runs the
/// remote command with `HOME` set to a temp home per target, so `~/tools` of the "host" is a directory of this test. Nothing
/// here touches a real host.
///
/// Probes (C10): check after writing / per target only -> [#oneMismatchedTarget_refusesAll_andWritesNothingAnywhere] red; drop
/// the phase-2 re-check -> [#aFileChangedBetweenPhases_isNotReplaced_andTheNewFileIsRemoved] red; compute the new md5 at run
/// time -> [#aLocalFileNotAtThePin_isRefused_withoutAnySshCall] red; drop the payload md5 check ->
/// [#aTruncatedPayload_isRefusedAsAPayloadMismatch_andNothingIsReplaced] red.
class BbInstallIT {
    private static final Path OPS_BB = BbFixtures.OPS_BB;
    private static final Path INSTALL = OPS_BB.resolve("install-bb-fields.sh");

    @TempDir
    Path dir;

    private Path log;
    private Path shim;
    private String oldBuildMd5;

    @BeforeEach
    void shim() throws IOException {
        assumeTrue(BbFixtures.linux(), "the remote side needs md5sum and base64 -d");
        log = dir.resolve("ssh.log");
        shim = BbFixtures.executable(dir.resolve("shim"),
                                     """
            #!/bin/bash
            # args: <target> <remote command words...>; stdin is the remote script. Logs the call, runs it in the target's home.
            target=$1; shift
            echo "$target $*" >> "%s"
            if [ -n "${SHIM_BEFORE_BUILD:-}" ] && [[ "$*" == *"-- bb-build "* ]] && [ ! -e "$SHIM_BEFORE_BUILD.done" ]; then
              touch "$SHIM_BEFORE_BUILD.done"; echo "# changed behind the install's back" >> "$HOME_BASE/${target#*@}/tools/bb-build"
            fi
            if [ "${SHIM_DOWN:-}" = "$target" ]; then exit 255; fi
            if [ -n "${SHIM_TRUNCATE:-}" ] && [[ "$*" == *"-- bb-build "* ]]; then
              # drop the first base64 line of the payload: a truncated transfer that still decodes
              HOME="$HOME_BASE/${target#*@}" bash -c "$*" < <(awk '!d && length($0)==76 && $0 !~ " " {d=1; next} {print}'); exit $?
            fi
            HOME="$HOME_BASE/${target#*@}" exec bash -c "$*"
            """.formatted(log));
    }

    /// a fake host `h`: `~/tools` holding the verbatim bigboy bb-build, the lib, and optional extras.
    private Path host(String name) throws Exception {
        var tools = Files.createDirectories(dir.resolve("homes").resolve(name).resolve("tools"));
        var old = BbFixtures.originalBbBuild();

        oldBuildMd5 = BbFixtures.md5(old);
        Files.write(tools.resolve("bb-build"), old);
        Files.write(tools.resolve("bb-queue-lib.sh"), libOld());
        Files.writeString(tools.resolve("bb-build.pre-cap5-20261004"), "an older backup\n");
        Files.write(tools.resolve("bb-queue"), BbFixtures.originalBbQueue());

        return tools;
    }

    /// The bigboy bb-queue-lib.sh (BB_LIB_OLD), vendored verbatim as the resource `bb/bb-queue-lib.sh.original` (md5 checked).
    private static byte[] libOld() throws IOException {
        try (var in = BbInstallIT.class.getResourceAsStream("/bb/bb-queue-lib.sh.original")) {
            assertThat(in).as("test resource bb/bb-queue-lib.sh.original").isNotNull();
            var bytes = in.readAllBytes();

            assertThat(BbFixtures.md5(bytes)).isEqualTo(BbFixtures.BB_LIB_OLD);

            return bytes;
        }
    }

    private BbFixtures.Outcome install(Path script, Map<String, String> extra, String... targets) throws Exception {
        var env = new HashMap<String, String>();

        env.put("PATH", System.getenv("PATH"));
        env.put("HOME",
                dir.resolve("mac-home").toString());
        env.put("BB_INSTALL_SSH", shim.toString());
        env.put("HOME_BASE",
                dir.resolve("homes").toString());
        env.putAll(extra);
        var command = new ArrayList<>(List.of("bash", script.toString()));

        command.addAll(List.of(targets));

        return BbFixtures.run(command, env, null, null);
    }

    private BbFixtures.Outcome install(String... targets) throws Exception {
        return install(INSTALL, Map.of(), targets);
    }

    private List<String> sshCalls() throws IOException {
        return Files.exists(log)
               ? Files.readAllLines(log)
               : List.of();
    }

    /// names, sizes, md5s and modes of everything under a tools directory
    private static List<String> listing(Path tools) throws IOException {
        try (Stream<Path> walk = Files.list(tools)) {
            return walk.sorted()
                       .map(path -> {
                                try {
                                    return path.getFileName()
                                         + " " + Files.size(path)
                                         + " " + BbFixtures.md5(path)
                                         + " " + PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
                                } catch (IOException e) {
                                    throw new IllegalStateException(e);
                                }
                            })
                       .collect(Collectors.toList());
        }
    }

    private static String pin(String name) throws IOException {
        var matcher = Pattern.compile("readonly " + name + "=([0-9a-f]{32})").matcher(Files.readString(INSTALL));

        assertThat(matcher.find()).as(name + " is pinned to an md5 in install-bb-fields.sh").isTrue();

        return matcher.group(1);
    }

    /// The bb-tickets before `progressAt` (BB_TICKETS_OLD), vendored verbatim as the resource `bb/bb-tickets.previous`.
    private static byte[] ticketsPrevious() throws IOException {
        try (var in = BbInstallIT.class.getResourceAsStream("/bb/bb-tickets.previous")) {
            assertThat(in).as("test resource bb/bb-tickets.previous").isNotNull();

            return in.readAllBytes();
        }
    }

    /// A host that already runs the previous bb-tickets is updated to the new one (not refused as a stranger's file).
    /// Mutation: accept only absent|NEW in phase 1 -> refused, exit 65, red.
    @Test
    void aPreviousBbTickets_isReplacedByTheNewOne() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-tickets"), ticketsPrevious());
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout().lines().toList()).contains("installed builder@h1 bb-tickets before=" + pin("BB_TICKETS_OLD")
                                                          + " after=" + pin("BB_TICKETS_NEW"));
        assertThat(tools.resolve("bb-tickets")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-tickets")));
    }

    @Test
    void pins_areTheReviewedFiles_andTheOldOnesAreTheBigboyOnes() throws Exception {
        assertThat(pin("BB_BUILD_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-build")));
        assertThat(pin("BB_TICKETS_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-tickets")));
        assertThat(pin("BB_LIB_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-queue-lib.sh")));
        assertThat(pin("BB_QUEUE_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-queue")));
        assertThat(pin("BB_TICKETS_OLD")).isEqualTo(BbFixtures.md5(ticketsPrevious()));
        assertThat(pin("BB_LIB_OLD")).isEqualTo(BbFixtures.BB_LIB_OLD).isEqualTo(BbFixtures.md5(libOld()));
        assertThat(pin("BB_QUEUE_OLD")).isEqualTo(BbFixtures.BB_QUEUE_OLD)
                  .isEqualTo(BbFixtures.md5(BbFixtures.originalBbQueue()));
        assertThat(pin("BB_BUILD_OLD")).isEqualTo(BbFixtures.BB_BUILD_OLD)
                  .isEqualTo(BbFixtures.md5(BbFixtures.originalBbBuild()));
        assertThat(pin("BB_BUILD_PREV")).isEqualTo(BbFixtures.md5(prev("bb-build")));
        assertThat(pin("BB_LIB_PREV")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh")));
        assertThat(pin("BB_QUEUE_PREV")).isEqualTo(BbFixtures.md5(prev("bb-queue")));
        assertThat(pin("BB_QUEUE_LIVE")).isEqualTo(BbFixtures.md5(prev("bb-queue.live")));
        assertThat(pin("BB_PORTGROUP_PREV")).isEqualTo(BbFixtures.md5(prev("bb-portgroup.py")));
        assertThat(pin("BB_BUILD_LIVE")).isEqualTo(BbFixtures.md5(prev("bb-build.live")));
        assertThat(pin("BB_NETNS_PREV")).isEqualTo(BbFixtures.md5(prev("bb-netns-run")));
        assertThat(pin("BB_NETNS_PREMOUNTS")).isEqualTo(BbFixtures.md5(prev("bb-netns-run.premounts")));
        assertThat(pin("BB_BUILD_PRE31")).isEqualTo(BbFixtures.md5(prev("bb-build.pre31")));
        assertThat(pin("BB_QUEUE_PRE31")).isEqualTo(BbFixtures.md5(prev("bb-queue.pre31")));
        assertThat(pin("BB_TICKETS_PRE31")).isEqualTo(BbFixtures.md5(prev("bb-tickets.pre31")));
        assertThat(pin("BB_BUILD_PRERC")).isEqualTo(BbFixtures.md5(prev("bb-build.prerc")));
        assertThat(pin("BB_QUEUE_PRERC")).isEqualTo(BbFixtures.md5(prev("bb-queue.prerc")));
        assertThat(pin("BB_BUILD_PREVIA")).isEqualTo(BbFixtures.md5(prev("bb-build.previa")));
        assertThat(pin("BB_QUEUE_PREVIA")).isEqualTo(BbFixtures.md5(prev("bb-queue.previa")));
        assertThat(pin("BB_MUTATE_PREVIA")).isEqualTo(BbFixtures.md5(prev("bb-mutate.previa")));
        assertThat(pin("BB_LIB_PRERC")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.prerc")));
        assertThat(pin("BB_WAIT_PRERC")).isEqualTo(BbFixtures.md5(prev("bb-wait.prerc")));
        assertThat(pin("BB_WAIT_PREREFUSED")).isEqualTo(BbFixtures.md5(prev("bb-wait.prerefused")));
        assertThat(pin("BB_AWAIT_PREREFUSED")).isEqualTo(BbFixtures.md5(prev("bb-await.prerefused")));
        assertThat(pin("BB_BUILD_PREMEM")).isEqualTo(BbFixtures.md5(prev("bb-build.premem")));
        assertThat(pin("BB_LIB_PREMEM")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.premem")));
        assertThat(pin("BB_QUEUE_PREMEM")).isEqualTo(BbFixtures.md5(prev("bb-queue.premem")));
        assertThat(pin("BB_BUILD_PRECAP")).isEqualTo(BbFixtures.md5(prev("bb-build.precap")));
        assertThat(pin("BB_BUILD_PREHELP")).isEqualTo(BbFixtures.md5(prev("bb-build.prehelp")));
        assertThat(pin("BB_LIB_PRELEDGER")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.preledger")));
        assertThat(pin("BB_QUEUE_PRELEDGER")).isEqualTo(BbFixtures.md5(prev("bb-queue.preledger")));
        assertThat(pin("BB_HOLD_PRELEDGER")).isEqualTo(BbFixtures.md5(prev("bb-hold.preledger")));
        assertThat(pin("BB_BUILD_PRESINCE")).isEqualTo(BbFixtures.md5(prev("bb-build.presince")));
        assertThat(pin("BB_BUILD_PREFIELDS")).isEqualTo(BbFixtures.md5(prev("bb-build.prefields")));
        assertThat(pin("BB_PORTGROUP_PRESINCE")).isEqualTo(BbFixtures.md5(prev("bb-portgroup.py.presince")));
        assertThat(pin("BB_BUILD_PRESESSION")).isEqualTo(BbFixtures.md5(prev("bb-build.presession")));
        assertThat(pin("BB_LIB_PRECAP")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.precap")));
        assertThat(pin("BB_QUEUE_PRECAP")).isEqualTo(BbFixtures.md5(prev("bb-queue.precap")));
        assertThat(pin("BB_LIB_PREOFFQ")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.preoffq")));
        assertThat(pin("BB_QUEUE_PREOFFQ")).isEqualTo(BbFixtures.md5(prev("bb-queue.preoffq")));
        assertThat(pin("BB_TICKETS_PREOFFQ")).isEqualTo(BbFixtures.md5(prev("bb-tickets.preoffq")));
        assertThat(pin("BB_HOLD_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-hold")));
        assertThat(pin("BB_WAIT_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-wait")));
        assertThat(pin("BB_AWAIT_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-await")));
        assertThat(pin("BB_NETNS_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-netns-run")));
        assertThat(pin("BB_PORTGROUP_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-portgroup.py")));
        assertThat(pin("BB_MODULES_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-modules.py")));
        assertThat(pin("BB_BUILD_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-build")));
        assertThat(pin("BB_MUTATE_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-mutate")));
        assertThat(pin("BB_MUTATE_OLD")).isEqualTo(BbFixtures.md5(prev("bb-mutate")));
        assertThat(pin("BB_CPRECORD_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-cp-record")));
        assertThat(pin("BB_TEST_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-test")));
        assertThat(pin("BB_TESTCOUNT_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-testcount")));
        assertThat(pin("BB_JBCTBOOT_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-jbct-bootstrap")));
        assertThat(pin("BB_BUILD_PREJBCT")).isEqualTo(BbFixtures.md5(prev("bb-build.prejbct")));
        assertThat(pin("BB_BUILD_PREHELP")).isEqualTo(BbFixtures.md5(prev("bb-build.prehelp")));
        assertThat(pin("BB_RESULT_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-result")));
        assertThat(pin("BB_COGC_NEW")).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-co-gc")));
        assertThat(pin("BB_RESULT_PRECP")).isEqualTo(BbFixtures.md5(prev("bb-result.precp")));
        assertThat(pin("BB_BUILD_PRE80")).isEqualTo(BbFixtures.md5(prev("bb-build.pre80")));
        assertThat(pin("BB_QUEUE_PRE80")).isEqualTo(BbFixtures.md5(prev("bb-queue.pre80")));
        assertThat(pin("BB_LIB_PRE80")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pre80")));
        assertThat(pin("BB_LIB_PRE88")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pre88")));
        assertThat(pin("BB_LIB_PRE90")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pre90")));
        assertThat(pin("BB_BUILD_PRE90")).isEqualTo(BbFixtures.md5(prev("bb-build.pre90")));
        assertThat(pin("BB_HOLD_PRE90")).isEqualTo(BbFixtures.md5(prev("bb-hold.pre90")));
        assertThat(pin("BB_QUEUE_PRE90")).isEqualTo(BbFixtures.md5(prev("bb-queue.pre90")));
        assertThat(pin("BB_WAIT_PRE90")).isEqualTo(BbFixtures.md5(prev("bb-wait.pre90")));
        assertThat(pin("BB_AWAIT_PRE90")).isEqualTo(BbFixtures.md5(prev("bb-await.pre90")));
        assertThat(pin("BB_MUTATE_PRE97")).isEqualTo(BbFixtures.md5(prev("bb-mutate.pre97")));
        assertThat(pin("BB_MUTATE_PRE100")).isEqualTo(BbFixtures.md5(prev("bb-mutate.pre100")));
        assertThat(pin("BB_RESULT_PRE80")).isEqualTo(BbFixtures.md5(prev("bb-result.pre80")));
        assertThat(pin("BB_WAIT_PRE80")).isEqualTo(BbFixtures.md5(prev("bb-wait.pre80")));
        assertThat(pin("BB_BUILD_PRE76")).isEqualTo(BbFixtures.md5(prev("bb-build.pre76")));
        assertThat(pin("BB_TEST_PRE76")).isEqualTo(BbFixtures.md5(prev("bb-test.pre76")));
        assertThat(pin("BB_BUILD_PRE86")).isEqualTo(BbFixtures.md5(prev("bb-build.pre86")));
        assertThat(pin("BB_TEST_PRE86")).isEqualTo(BbFixtures.md5(prev("bb-test.pre86")));
        assertThat(pin("BB_BUILD_PRE91")).isEqualTo(BbFixtures.md5(prev("bb-build.pre91")));
        assertThat(pin("BB_BUILD_PRE102")).isEqualTo(BbFixtures.md5(prev("bb-build.pre102")));
        assertThat(pin("BB_BUILD_PRE112")).isEqualTo(BbFixtures.md5(prev("bb-build.pre112")));
        assertThat(pin("BB_MODULES_PRE112")).isEqualTo(BbFixtures.md5(prev("bb-modules.py.pre112")));
        assertThat(pin("BB_LIB_PRE116")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pre116")));
        assertThat(pin("BB_LIB_PRE130")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pre130")));
        assertThat(pin("BB_BUILD_PRE116")).isEqualTo(BbFixtures.md5(prev("bb-build.pre116")));
        assertThat(pin("BB_MUTATE_PRE116")).isEqualTo(BbFixtures.md5(prev("bb-mutate.pre116")));
        assertThat(pin("BB_MUTATE_PRE135")).isEqualTo(BbFixtures.md5(prev("bb-mutate.pre135")));
        assertThat(pin("BB_MUTATE_PRE167")).isEqualTo(BbFixtures.md5(prev("bb-mutate.pre167")));
        assertThat(pin("BB_BUILD_PRE133")).isEqualTo(BbFixtures.md5(prev("bb-build.pre133")));
        assertThat(pin("BB_BUILD_PRE131")).isEqualTo(BbFixtures.md5(prev("bb-build.pre131")));
        assertThat(pin("BB_BUILD_PRE164")).isEqualTo(BbFixtures.md5(prev("bb-build.pre164")));
        assertThat(pin("BB_LIB_PRE164")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pre164")));
        assertThat(pin("BB_BUILD_PRES0A")).isEqualTo(BbFixtures.md5(prev("bb-build.pres0a")));
        assertThat(pin("BB_LIB_PRES0A")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pres0a")));
        assertThat(pin("BB_HOLD_PRES0A")).isEqualTo(BbFixtures.md5(prev("bb-hold.pres0a")));
        assertThat(pin("BB_BUILD_PRE189")).isEqualTo(BbFixtures.md5(prev("bb-build.pre189")));
        assertThat(pin("BB_TEST_PRE189")).isEqualTo(BbFixtures.md5(prev("bb-test.pre189")));
        assertThat(pin("BB_LIB_PRE189")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.pre189")));
        assertThat(pin("BB_LIB_PRESNAP")).isEqualTo(BbFixtures.md5(prev("bb-queue-lib.sh.presnap")));
        assertThat(pin("BB_RESULT_PRE189")).isEqualTo(BbFixtures.md5(prev("bb-result.pre189")));
        assertThat(pin("BB_MUTATE_PRE189")).isEqualTo(BbFixtures.md5(prev("bb-mutate.pre189")));
        assertThat(pin("BB_TICKETS_PRE189")).isEqualTo(BbFixtures.md5(prev("bb-tickets.pre189")));
        assertThat(pin("BB_RESULT_PRE131")).isEqualTo(BbFixtures.md5(prev("bb-result.pre131")));
        assertThat(pin("BB_WAIT_PRE131")).isEqualTo(BbFixtures.md5(prev("bb-wait.pre131")));
        assertThat(pin("BB_AWAIT_PRE131")).isEqualTo(BbFixtures.md5(prev("bb-await.pre131")));
        assertThat(pin("BB_COGC_PRE154")).isEqualTo(BbFixtures.md5(prev("bb-co-gc.pre154")));
    }

    /// The bb-test lane helpers go in before bb-build (which calls bb-cp-record); a host holding a stranger's bb-test is refused, naming the one pin and
    /// `absent` is accepted. Mutation: drop a helper from accepted_of's new_of fallback or from FILES -> red.
    @Test
    void theBbTestLaneHelpers_areInstalledBeforeBbBuild_andAStrangersCopyIsRefused() throws Exception {
        var tools = host("h1");
        var run = install("builder@h1");
        var lines = run.stdout().lines().toList();

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(lines.stream().filter(l -> l.contains(" bb-cp-record ")).findFirst().orElseThrow()).isEqualTo("installed builder@h1 bb-cp-record before=absent after=" + pin("BB_CPRECORD_NEW"));
        assertThat(lines.indexOf("installed builder@h1 bb-cp-record before=absent after=" + pin("BB_CPRECORD_NEW"))).isLessThan(lines.indexOf("installed builder@h1 bb-build before=" + BbFixtures.BB_BUILD_OLD
                                                                                                                                             + " after=" + pin("BB_BUILD_NEW")));
        Files.writeString(tools.resolve("bb-test"), "a stranger's bb-test\n");
        var before = listing(tools);
        var refused = install("builder@h1");

        assertThat(refused.rc()).isEqualTo(65);
        assertThat(refused.stdout().trim()).isEqualTo("refused builder@h1 bb-test installed=" + BbFixtures.md5("a stranger's bb-test\n".getBytes())
                                                     + " expected=" + pin("BB_TEST_PRE76")
                                                     + "|" + pin("BB_TEST_PRE86")
                                                     + "|" + pin("BB_TEST_PRE189")
                                                     + "|" + pin("BB_TEST_NEW"));
        assertThat(listing(tools)).isEqualTo(before);
    }

    /// The 2026-11-09 repo version of bb-build, bb-queue-lib.sh or bb-queue (what cloudbb-3 holds), vendored verbatim as `bb/<name>.prev`.
    private static byte[] prev(String name) throws IOException {
        try (var in = BbInstallIT.class.getResourceAsStream("/bb/" + name + ".prev")) {
            assertThat(in).as("test resource bb/" + name + ".prev").isNotNull();

            return in.readAllBytes();
        }
    }

    private static final List<String> NEW_FILES = List.of("bb-cp-record",
                                                          "bb-test",
                                                          "bb-testcount",
                                                          "bb-mutate",
                                                          "bb-hold",
                                                          "bb-wait",
                                                          "bb-await",
                                                          "bb-netns-run",
                                                          "bb-portgroup.py",
                                                          "bb-modules.py",
                                                          "bb-jbct-bootstrap",
                                                          "bb-result");

    @Test
    void success_installsAllFourFiles_keepsBackups_andASecondRunChangesNothing() throws Exception {
        var tools = host("h1");
        var oldBuild = Files.readAllBytes(tools.resolve("bb-build"));
        var oldInode = Files.readAttributes(tools.resolve("bb-build"), "unix:ino").get("ino");
        var otherBackup = tools.resolve("bb-build.pre-cap5-20261004");
        var first = install("builder@h1");

        assertThat(first.rc()).as(first.stdout() + first.stderr()).isZero();
        assertThat(first.stdout().lines().toList()).containsExactly("installed builder@h1 bb-cp-record before=absent after=" + pin("BB_CPRECORD_NEW"),
                                                                    "installed builder@h1 bb-test before=absent after=" + pin("BB_TEST_NEW"),
                                                                    "installed builder@h1 bb-testcount before=absent after=" + pin("BB_TESTCOUNT_NEW"),
                                                                    "installed builder@h1 bb-tickets before=absent after=" + pin("BB_TICKETS_NEW"),
                                                                    "installed builder@h1 bb-hold before=absent after=" + pin("BB_HOLD_NEW"),
                                                                    "installed builder@h1 bb-wait before=absent after=" + pin("BB_WAIT_NEW"),
                                                                    "installed builder@h1 bb-await before=absent after=" + pin("BB_AWAIT_NEW"),
                                                                    "installed builder@h1 bb-netns-run before=absent after=" + pin("BB_NETNS_NEW"),
                                                                    "installed builder@h1 bb-portgroup.py before=absent after=" + pin("BB_PORTGROUP_NEW"),
                                                                    "installed builder@h1 bb-modules.py before=absent after=" + pin("BB_MODULES_NEW"),
                                                                    "installed builder@h1 bb-jbct-bootstrap before=absent after=" + pin("BB_JBCTBOOT_NEW"),
                                                                    "installed builder@h1 bb-result before=absent after=" + pin("BB_RESULT_NEW"),
                                                                    "installed builder@h1 bb-co-gc before=absent after=" + pin("BB_COGC_NEW"),
                                                                    "installed builder@h1 bb-queue-lib.sh before=" + BbFixtures.BB_LIB_OLD
                                                                   + " after=" + pin("BB_LIB_NEW"),
                                                                    "installed builder@h1 bb-queue before=" + BbFixtures.BB_QUEUE_OLD
                                                                   + " after=" + pin("BB_QUEUE_NEW"),
                                                                    "installed builder@h1 bb-build before=" + BbFixtures.BB_BUILD_OLD
                                                                   + " after=" + pin("BB_BUILD_NEW"),
                                                                    "installed builder@h1 bb-mutate before=absent after=" + pin("BB_MUTATE_NEW"));
        assertThat(tools.resolve("bb-build")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-build")));
        assertThat(tools.resolve("bb-tickets")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-tickets")));
        for (var f : NEW_FILES) {
            assertThat(tools.resolve(f)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(f)));
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(tools.resolve(f)))).as(f)
                      .isEqualTo("rwxr-xr-x");
        }

        assertThat(tools.resolve("bb-build.bak-" + BbFixtures.BB_BUILD_OLD)).hasBinaryContent(oldBuild);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(tools.resolve("bb-build")))).isEqualTo("rwxr-xr-x");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(tools.resolve("bb-tickets")))).isEqualTo("rwxr-xr-x");
        assertThat(Files.readAttributes(tools.resolve("bb-build"),
                                        "unix:ino").get("ino")).as("replaced by rename, never overwritten in place")
                  .isNotEqualTo(oldInode);
        assertThat(otherBackup).hasContent("an older backup\n");
        assertThat(tools.resolve("bb-queue-lib.sh")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-queue-lib.sh")));
        assertThat(tools.resolve("bb-queue")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-queue")));
        assertThat(tools.resolve("bb-queue-lib.sh.bak-" + BbFixtures.BB_LIB_OLD)).hasBinaryContent(libOld());
        assertThat(tools.resolve("bb-queue.bak-" + BbFixtures.BB_QUEUE_OLD)).hasBinaryContent(BbFixtures.originalBbQueue());
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(tools.resolve("bb-queue")))).isEqualTo("rwxr-xr-x");
        try (var names = Files.list(tools)) {
            assertThat(names.map(path -> path.getFileName()
                                             .toString()).filter(name -> name.endsWith(".new"))).isEmpty();
        }

        var after = listing(tools);
        var calls = sshCalls().size();
        var second = install("builder@h1");

        assertThat(second.rc()).as(second.stdout() + second.stderr()).isZero();
        assertThat(second.stdout().lines().toList()).containsExactly("unchanged builder@h1 bb-cp-record " + pin("BB_CPRECORD_NEW"),
                                                                     "unchanged builder@h1 bb-test " + pin("BB_TEST_NEW"),
                                                                     "unchanged builder@h1 bb-testcount " + pin("BB_TESTCOUNT_NEW"),
                                                                     "unchanged builder@h1 bb-tickets " + pin("BB_TICKETS_NEW"),
                                                                     "unchanged builder@h1 bb-hold " + pin("BB_HOLD_NEW"),
                                                                     "unchanged builder@h1 bb-wait " + pin("BB_WAIT_NEW"),
                                                                     "unchanged builder@h1 bb-await " + pin("BB_AWAIT_NEW"),
                                                                     "unchanged builder@h1 bb-netns-run " + pin("BB_NETNS_NEW"),
                                                                     "unchanged builder@h1 bb-portgroup.py " + pin("BB_PORTGROUP_NEW"),
                                                                     "unchanged builder@h1 bb-modules.py " + pin("BB_MODULES_NEW"),
                                                                     "unchanged builder@h1 bb-jbct-bootstrap " + pin("BB_JBCTBOOT_NEW"),
                                                                     "unchanged builder@h1 bb-result " + pin("BB_RESULT_NEW"),
                                                                     "unchanged builder@h1 bb-co-gc " + pin("BB_COGC_NEW"),
                                                                     "unchanged builder@h1 bb-queue-lib.sh " + pin("BB_LIB_NEW"),
                                                                     "unchanged builder@h1 bb-queue " + pin("BB_QUEUE_NEW"),
                                                                     "unchanged builder@h1 bb-build " + pin("BB_BUILD_NEW"),
                                                                     "unchanged builder@h1 bb-mutate " + pin("BB_MUTATE_NEW"));
        assertThat(listing(tools)).isEqualTo(after);
        assertThat(sshCalls()).as("the second run only probes").hasSize(calls + 1);
    }

    /// cloudbb-3 shape: the 2026-11-09 repo set (bb-build/lib/queue at PREV, bb-hold at the host snapshot, no bb-wait/bb-netns-run) is an
    /// accepted upgrade source; every file ends at the live pin and the replaced ones are backed up under their old md5.
    @Test
    void aHostAtThePreviousRepoSet_isUpgraded() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-build"), prev("bb-build"));
        Files.write(tools.resolve("bb-queue-lib.sh"), prev("bb-queue-lib.sh"));
        Files.write(tools.resolve("bb-queue"), prev("bb-queue"));
        Files.writeString(tools.resolve("bb-hold"), "the snapshot hold\n");
        Files.write(tools.resolve("bb-portgroup.py"), prev("bb-portgroup.py"));
        var run = install(INSTALL, Map.of(), "builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(run.stdout()).as("an off-pin bb-hold is still refused")
                  .contains("refused builder@h1 bb-hold installed=");
        Files.delete(tools.resolve("bb-hold"));
        var ok = install("builder@h1");

        assertThat(ok.rc()).as(ok.stdout() + ok.stderr()).isZero();
        assertThat(ok.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PREV")
                                        + " after=" + pin("BB_BUILD_NEW"),
                                         "installed builder@h1 bb-queue-lib.sh before=" + pin("BB_LIB_PREV")
                                        + " after=" + pin("BB_LIB_NEW"),
                                         "installed builder@h1 bb-queue before=" + pin("BB_QUEUE_PREV")
                                        + " after=" + pin("BB_QUEUE_NEW"));
        assertThat(ok.stdout()).contains("installed builder@h1 bb-portgroup.py before=" + pin("BB_PORTGROUP_PREV")
                                        + " after=" + pin("BB_PORTGROUP_NEW"));
        assertThat(tools.resolve("bb-portgroup.py.bak-" + pin("BB_PORTGROUP_PREV"))).hasBinaryContent(prev("bb-portgroup.py"));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PREV"))).hasBinaryContent(prev("bb-build"));
    }

    /// The bb-build the 2026-11-11 hosts run (BB_BUILD_LIVE, no requireDocker flag) is an accepted source and is replaced, backed up under its md5.
    @Test
    void aHostRunningTheLiveBbBuild_isUpdatedToTheOneThatRequiresDocker() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.live"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_LIVE")
                                         + " after=" + pin("BB_BUILD_NEW"));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_LIVE"))).hasBinaryContent(prev("bb-build.live"));
    }

    /// The bb-build, bb-queue and bb-tickets live since #23 (BB_*_PRE31: flag always on, no [no-requireDocker] mark, capital-letter ticket keys dropped) are accepted sources and are replaced, backed up under their md5.
    @Test
    void aHostRunningThePre31Tools_isUpdatedToTheOnesThatKnowTheOptOut() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        for (var name : List.of("bb-build", "bb-queue", "bb-tickets")) {
            Files.write(tools.resolve(name), prev(name + ".pre31"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var name : List.of("bb-build", "bb-queue", "bb-tickets")) {
            var key = name.toUpperCase().replace('-', '_') + "_";

            assertThat(run.stdout()).contains("installed builder@h1 " + name
                                             + " before=" + pin(key + "PRE31")
                                             + " after=" + pin(key + "NEW"));
            assertThat(tools.resolve(name)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(name)));
        }

        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PRE31"))).hasBinaryContent(prev("bb-build.pre31"));
    }

    /// The bb-build, bb-queue-lib.sh, bb-queue and bb-wait live since #33 (BB_*_PRERC: the ticket rc= was read from .bb/rc) are accepted sources and are replaced, backed up under their md5.
    @Test
    void aHostRunningThePreRcTools_isUpdatedToTheOnesThatRecordTheExitStatus() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        var names = List.of("bb-build", "bb-queue", "bb-queue-lib.sh", "bb-wait");

        for (var name : names) {
            Files.write(tools.resolve(name), prev(name + ".prerc"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var name : names) {
            var key = (name.equals("bb-queue-lib.sh")
                       ? "BB_LIB"
                       : name.toUpperCase().replace('-', '_')) + "_";

            assertThat(run.stdout()).contains("installed builder@h1 " + name
                                             + " before=" + pin(key + "PRERC")
                                             + " after=" + pin(key + "NEW"));
            assertThat(tools.resolve(name)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(name)));
            assertThat(tools.resolve(name + ".bak-" + pin(key + "PRERC"))).hasBinaryContent(prev(name + ".prerc"));
        }
    }

    /// The bb-build, bb-queue and bb-mutate before issue #46 (BB_*_PREVIA: no via= field, no [mutant] mark, no BB_VIA) are accepted sources and are replaced, backed up under their md5.
    @Test
    void aHostRunningThePreViaTools_isUpdatedToTheOnesThatMarkMutantRuns() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        var names = List.of("bb-build", "bb-queue", "bb-mutate");

        for (var name : names) {
            Files.write(tools.resolve(name), prev(name + ".previa"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var name : names) {
            var key = name.toUpperCase().replace('-', '_') + "_";

            assertThat(run.stdout()).contains("installed builder@h1 " + name
                                             + " before=" + pin(key + "PREVIA")
                                             + " after=" + pin(key + "NEW"));
            assertThat(tools.resolve(name)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(name)));
            assertThat(tools.resolve(name + ".bak-" + pin(key + "PREVIA"))).hasBinaryContent(prev(name + ".previa"));
        }
    }

    /// The bb-build, bb-queue-lib.sh and bb-queue before issue #53 (BB_*_PREMEM: no memory floor, no MEMORY GATE line, pick without the caller id) are accepted sources and are replaced, backed up under their md5.
    @Test
    void aHostRunningThePreMemoryFloorQueue_isUpdatedToTheOneThatHoldsBelowTheFloor() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        var names = List.of("bb-build", "bb-queue-lib.sh", "bb-queue");

        for (var name : names) {
            Files.write(tools.resolve(name), prev(name + ".premem"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var name : names) {
            var key = switch (name) {
                case "bb-build" -> "BB_BUILD_";
                case "bb-queue-lib.sh" -> "BB_LIB_";
                default -> "BB_QUEUE_";
            };

            assertThat(run.stdout()).contains("installed builder@h1 " + name
                                             + " before=" + pin(key + "PREMEM")
                                             + " after=" + pin(key + "NEW"));
            assertThat(tools.resolve(name)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(name)));
            assertThat(tools.resolve(name + ".bak-" + pin(key + "PREMEM"))).hasBinaryContent(prev(name + ".premem"));
        }
    }

    /// The bb-build, bb-queue-lib.sh and bb-queue of issue #53 (BB_*_PRECAP: no host reactor cap, no off-queue JVM headroom, no HOST CAP line) are accepted sources and are replaced, backed up under their md5.
    @Test
    void aHostRunningThePreHostCapQueue_isUpdatedToTheOneWithTheHostCap() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        var names = List.of("bb-build", "bb-queue-lib.sh", "bb-queue");

        for (var name : names) {
            Files.write(tools.resolve(name), prev(name + ".precap"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var name : names) {
            var key = switch (name) {
                case "bb-build" -> "BB_BUILD_";
                case "bb-queue-lib.sh" -> "BB_LIB_";
                default -> "BB_QUEUE_";
            };

            assertThat(run.stdout()).contains("installed builder@h1 " + name
                                             + " before=" + pin(key + "PRECAP")
                                             + " after=" + pin(key + "NEW"));
            assertThat(tools.resolve(name)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(name)));
            assertThat(tools.resolve(name + ".bak-" + pin(key + "PRECAP"))).hasBinaryContent(prev(name + ".precap"));
        }
    }

    /// The bb-queue-lib.sh and bb-queue of #66 and the bb-hold of #56 (BB_*_PRELEDGER: the cap counted reactors by process pattern; the
    /// 2026-11-19 CTO ruling replaced that with the launch ledger) are accepted sources and are replaced, backed up under their md5.
    @Test
    void aHostRunningThePreLedgerQueue_isUpdatedToTheLaunchLedger() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        var names = List.of("bb-queue-lib.sh", "bb-queue", "bb-hold");

        for (var name : names) {
            Files.write(tools.resolve(name), prev(name + ".preledger"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var name : names) {
            var key = switch (name) {
                case "bb-queue-lib.sh" -> "BB_LIB_";
                case "bb-queue" -> "BB_QUEUE_";
                default -> "BB_HOLD_";
            };

            assertThat(run.stdout()).contains("installed builder@h1 " + name
                                             + " before=" + pin(key + "PRELEDGER")
                                             + " after=" + pin(key + "NEW"));
            assertThat(tools.resolve(name)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(name)));
            assertThat(tools.resolve(name + ".bak-" + pin(key + "PRELEDGER"))).hasBinaryContent(prev(name + ".preledger"));
        }
    }

    /// The bb-build of #64/#66 (BB_BUILD_PREHELP: no bb-cp-record hook, no BB_LAUNCH, no launch ledger) is an accepted source and is replaced, backed up under its md5.
    @Test
    void aHostRunningThePreBbTestBuild_isUpdatedToTheOneWithTheClasspathRecord() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.prehelp"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PREHELP")
                                         + " after=" + pin("BB_BUILD_NEW"));
        assertThat(tools.resolve("bb-build")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-build")));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PREHELP"))).hasBinaryContent(prev("bb-build.prehelp"));
    }

    /// The bb-build and bb-portgroup.py before `--since` (BB_BUILD_PRESINCE, BB_PORTGROUP_PRESINCE) are accepted sources and are replaced, backed up under their md5.
    @Test
    void aHostRunningThePreSinceBuild_isUpdatedToTheOneWithSince() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.presince"));
        Files.write(tools.resolve("bb-portgroup.py"), prev("bb-portgroup.py.presince"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRESINCE")
                                         + " after=" + pin("BB_BUILD_NEW"),
                                          "installed builder@h1 bb-portgroup.py before=" + pin("BB_PORTGROUP_PRESINCE")
                                         + " after=" + pin("BB_PORTGROUP_NEW"));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PRESINCE"))).hasBinaryContent(prev("bb-build.presince"));
        assertThat(tools.resolve("bb-portgroup.py.bak-" + pin("BB_PORTGROUP_PRESINCE"))).hasBinaryContent(prev("bb-portgroup.py.presince"));
    }

    /// The bb-build of #63 (BB_BUILD_PREFIELDS: --since, no bb-cp-record hook, no BB_LAUNCH, no launch ledger) is an accepted source and is
    /// replaced, backed up under its md5. Mutation: drop BB_BUILD_PREFIELDS from accepted_of -> refused bb-build, exit 65, red.
    @Test
    void aHostRunningTheSinceBuild_isUpdatedToTheOneWithTheClasspathRecord() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.prefields"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PREFIELDS")
                                         + " after=" + pin("BB_BUILD_NEW"));
        assertThat(tools.resolve("bb-build")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-build")));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PREFIELDS"))).hasBinaryContent(prev("bb-build.prefields"));
    }

    /// The bb-queue-lib.sh, bb-queue and bb-tickets before the off-queue reactor list (BB_*_PREOFFQ, 2026-11-20) are accepted sources and are
    /// replaced, backed up under their md5. Mutation: leave a PREOFFQ out of its accepted list -> the install is refused (65), red.
    @Test
    void aHostRunningThePreOffQueueTools_isUpdatedToTheOnesThatListOffQueueReactors() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        var names = List.of("bb-queue-lib.sh", "bb-queue", "bb-tickets");

        for (var name : names) {
            Files.write(tools.resolve(name), prev(name + ".preoffq"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var name : names) {
            var key = switch (name) {
                case "bb-queue-lib.sh" -> "BB_LIB_";
                case "bb-queue" -> "BB_QUEUE_";
                default -> "BB_TICKETS_";
            };

            assertThat(run.stdout()).contains("installed builder@h1 " + name
                                             + " before=" + pin(key + "PREOFFQ")
                                             + " after=" + pin(key + "NEW"));
            assertThat(tools.resolve(name)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(name)));
            if (!name.equals("bb-tickets")) {
                // the installer backs up every file but bb-tickets
                assertThat(tools.resolve(name + ".bak-" + pin(key + "PREOFFQ"))).hasBinaryContent(prev(name + ".preoffq"));
            }
        }
    }

    /// The bb-netns-run of 2026-11-11 (BB_NETNS_PREV, no docker socket in the container; live on c3/c4/d1) is an accepted source and is replaced, backed up under its md5.
    @Test
    void aHostRunningThePreviousNetnsRun_isUpdatedToTheOneThatReachesDocker() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-netns-run"), prev("bb-netns-run"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-netns-run before=" + pin("BB_NETNS_PREV")
                                         + " after=" + pin("BB_NETNS_NEW"));
        assertThat(tools.resolve("bb-netns-run")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-netns-run")));
        assertThat(tools.resolve("bb-netns-run.bak-" + pin("BB_NETNS_PREV"))).hasBinaryContent(prev("bb-netns-run"));
    }

    /// The bb-netns-run live since 2026-11-12 (BB_NETNS_PREMOUNTS: docker socket, whole $HOME mounted rw; #76) is an accepted source and is replaced, backed up under its md5.
    @Test
    void aHostRunningTheNetnsRunWithTheWholeHomeMounted_isUpdatedToTheNarrowMounts() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-netns-run"), prev("bb-netns-run.premounts"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-netns-run before=" + pin("BB_NETNS_PREMOUNTS")
                                         + " after=" + pin("BB_NETNS_NEW"));
        assertThat(tools.resolve("bb-netns-run")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-netns-run")));
        assertThat(tools.resolve("bb-netns-run.bak-" + pin("BB_NETNS_PREMOUNTS"))).hasBinaryContent(prev("bb-netns-run.premounts"));
    }

    /// The bb-queue the 2026-11-11 hosts run (BB_QUEUE_LIVE) printed a header the worker could not parse; it is an accepted source and is replaced.
    @Test
    void aHostRunningTheLiveBbQueue_isUpdatedToTheCompatibleOne() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-queue"), prev("bb-queue.live"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-queue before=" + pin("BB_QUEUE_LIVE")
                                         + " after=" + pin("BB_QUEUE_NEW"));
        assertThat(tools.resolve("bb-queue")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-queue")));
    }

    /// bb-jbct-bootstrap (2026-11-19): absent before its first install, installed BEFORE the bb-build that calls it; a host's bb-build at the
    /// previous pin (BB_BUILD_PREJBCT, no hook) is an accepted source, replaced and backed up under its md5.
    /// Mutation: move bb-jbct-bootstrap behind bb-build in FILES -> the order assertion is red.
    @Test
    void theJbctBootstrapHelper_isInstalledBeforeTheBbBuildThatCallsIt_andAPreviousBbBuildIsUpgraded() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-build"), prev("bb-build.prejbct"));
        var run = install("builder@h1");
        var lines = run.stdout().lines().toList();

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(lines).contains("installed builder@h1 bb-jbct-bootstrap before=absent after=" + pin("BB_JBCTBOOT_NEW"),
                                   "installed builder@h1 bb-build before=" + pin("BB_BUILD_PREJBCT")
                                  + " after=" + pin("BB_BUILD_NEW"));
        assertThat(lines.indexOf("installed builder@h1 bb-jbct-bootstrap before=absent after=" + pin("BB_JBCTBOOT_NEW"))).isLessThan(lines.indexOf("installed builder@h1 bb-build before=" + pin("BB_BUILD_PREJBCT")
                                                                                                                                                  + " after=" + pin("BB_BUILD_NEW")));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PREJBCT"))).hasBinaryContent(prev("bb-build.prejbct"));
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(tools.resolve("bb-jbct-bootstrap")))).isEqualTo("rwxr-xr-x");
    }

    /// bb-result: absent before its first install. The bb-build the hosts run now (BB_BUILD_PREJBCT, soon BB_BUILD_PREHELP = #64's) are both accepted
    /// sources for the --help bb-build; each is replaced and backed up under its md5.
    /// Mutation: drop BB_BUILD_PREHELP from accepted_of -> the PREHELP row is refused, exit 65, red.
    @Test
    void bothBbBuildsThatPrecedeTheHelpOne_areAcceptedAndReplaced_andBbResultIsInstalled() throws Exception {
        for (var old : List.of("prejbct", "prehelp", "presince", "prefields")) {
            var tools = host("h-" + old);

            Files.write(tools.resolve("bb-build"), prev("bb-build." + old));
            var run = install("builder@h-" + old);
            var pinName = "BB_BUILD_PRE" + old.substring(3).toUpperCase();

            assertThat(run.rc()).as(old + ": " + run.stdout() + run.stderr()).isZero();
            assertThat(run.stdout().lines().toList()).contains("installed builder@h-" + old
                                                              + " bb-result before=absent after=" + pin("BB_RESULT_NEW"),
                                                               "installed builder@h-" + old
                                                              + " bb-build before=" + pin(pinName)
                                                              + " after=" + pin("BB_BUILD_NEW"));
            assertThat(tools.resolve("bb-build.bak-" + pin(pinName))).hasBinaryContent(prev("bb-build." + old));
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(tools.resolve("bb-result")))).isEqualTo("rwxr-xr-x");
        }
    }

    /// A bb-jbct-bootstrap on a host that is not the pinned file is refused (exit 65, nothing written anywhere), naming the one accepted pin.
    /// Mutation: accept any md5 for bb-jbct-bootstrap in phase 1 -> exit 0, red.
    @Test
    void aStrangersJbctBootstrapHelper_isRefused_withTheOnePinNamed_andNothingIsWritten() throws Exception {
        var tools = host("h1");

        Files.writeString(tools.resolve("bb-jbct-bootstrap"), "someone else's helper\n");
        var before = listing(tools);
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(run.stdout().lines().toList()).containsExactly("refused builder@h1 bb-jbct-bootstrap installed=" + BbFixtures.md5("someone else's helper\n".getBytes())
                                                                 + " expected=" + pin("BB_JBCTBOOT_NEW"));
        assertThat(listing(tools)).isEqualTo(before);
    }

    /// The bb-mutate on all four hosts (BB_MUTATE_OLD, batch credit unsound for multi-module specs) is an accepted source and is replaced, backed up under its md5.
    @Test
    void aHostRunningTheOldBbMutate_isUpdatedToTheBatchSoundOne() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-mutate"), prev("bb-mutate"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-mutate before=" + pin("BB_MUTATE_OLD")
                                         + " after=" + pin("BB_MUTATE_NEW"));
        assertThat(tools.resolve("bb-mutate")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-mutate")));
        assertThat(tools.resolve("bb-mutate.bak-" + pin("BB_MUTATE_OLD"))).hasBinaryContent(prev("bb-mutate"));
    }

    /// The class behind vbt7 P1: a pin set that refuses what the hosts run today blocks every install. `bb/live-md5s` holds the ~/tools md5s
    /// read from cloudbb-5 on 2026-11-21, one line per FILES entry; `bb/live-md5s.since` is that set after the owner installs #63 (bb-build
    /// BB_BUILD_PREFIELDS, bb-portgroup.py BB_PORTGROUP_NEW, bb-modules.py BB_MODULES_NEW). Each host state is one row. A host is built holding exactly that set (each md5 resolved to the repo
    /// file or a vendored `.prev`), and the install must accept it: exit 0, every live file either unchanged or replaced and backed up.
    /// Mutation: drop the bb-result case from accepted_of (bb-result then accepts only BB_RESULT_NEW) -> refused bb-result, exit 65, red.
    @Test
    void aHostAtTodaysLiveMd5s_isAcceptedForEveryFile_andUpgraded() throws Exception {
        installOntoTheLiveSet("live-md5s");
    }

    /// Mutation: drop BB_BUILD_PREFIELDS from accepted_of -> refused bb-build, exit 65, red.
    @Test
    void aHostAtTheLiveSetWithSinceInstalled_isAcceptedForEveryFile_andUpgraded() throws Exception {
        installOntoTheLiveSet("live-md5s.since");
    }

    /// Mutation: drop BB_BUILD_PRESESSION from accepted_of -> refused bb-build (the #79 build the owner installs), exit 65, red.
    @Test
    void aHostAtTheLiveSetWithTheSessionFieldsFixInstalled_isAcceptedForEveryFile_andUpgraded() throws Exception {
        installOntoTheLiveSet("live-md5s.since79");
    }

    /// #131 changed four files (bb-build, bb-result, bb-wait, bb-await): a host holding main's copies of all four (their BB_*_PRE131 pins) is accepted and upgraded, each backed up.
    /// Mutation: drop BB_BUILD_PRE131, BB_RESULT_PRE131, BB_WAIT_PRE131 or BB_AWAIT_PRE131 from accepted_of -> refused <file>, exit 65, red.
    @Test
    void aHostAtTheVersionsBefore131_isAcceptedForEveryFile_andUpgraded() throws Exception {
        installOntoTheLiveSet("live-md5s.pre131");
    }

    /// #154 changed bb-co-gc, which every host already holds: a host holding main's copy (BB_COGC_PRE154) is accepted and upgraded, backed up.
    /// Mutation: drop BB_COGC_PRE154 from accepted_of -> refused bb-co-gc, exit 65, red.
    @Test
    void aHostAtTheBb_co_gcBefore154_isAcceptedAndUpgraded() throws Exception {
        installOntoTheLiveSet("live-md5s.pre154");
    }

    private void installOntoTheLiveSet(String resource) throws Exception {
        var live = new java.util.LinkedHashMap<String, String>();

        try (var in = BbInstallIT.class.getResourceAsStream("/bb/" + resource)) {
            assertThat(in).as("test resource bb/" + resource).isNotNull();
            for (var line : new String(in.readAllBytes()).lines().filter(l -> !l.isBlank() && !l.startsWith("#")).toList()) {
                var f = line.split(" ");

                live.put(f[0], f[1].equals("repo") ? BbFixtures.md5(OPS_BB.resolve(f[0])) : f[1]);
            }
        }

        var files = Pattern.compile("(?m)^FILES=\\(([^)]*)\\)").matcher(Files.readString(INSTALL));

        assertThat(files.find()).as("FILES=(...) in install-bb-fields.sh").isTrue();
        assertThat(live.keySet()).as("bb/" + resource + " names every FILES entry, and only those")
                  .containsExactlyInAnyOrder(files.group(1).trim().split("\\s+"));
        var candidates = new HashMap<String, byte[]>();

        try (Stream<Path> walk = Files.list(Path.of(BbInstallIT.class.getResource("/bb").toURI()))) {
            for (var path : walk.filter(p -> p.getFileName()
                                              .toString()
                                              .endsWith(".prev")).toList()) {
                var bytes = Files.readAllBytes(path);

                candidates.putIfAbsent(BbFixtures.md5(bytes), bytes);
            }
        }

        for (var f : live.keySet()) {
            var bytes = Files.readAllBytes(OPS_BB.resolve(f));

            candidates.put(BbFixtures.md5(bytes), bytes);
        }

        var tools = host("h-live");

        for (var e : live.entrySet()) {
            if (e.getValue().equals("absent")) {
                continue;
            }

            assertThat(candidates).as("live " + e.getKey()
                                     + " " + e.getValue()
                                     + " is the repo file or a vendored .prev")
                      .containsKey(e.getValue());
            Files.write(tools.resolve(e.getKey()),
                        candidates.get(e.getValue()));
        }

        var run = install("builder@h-live");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        for (var e : live.entrySet()) {
            var after = BbFixtures.md5(OPS_BB.resolve(e.getKey()));
            var expected = e.getValue().equals(after)
                           ? "unchanged builder@h-live " + e.getKey()
                           : "installed builder@h-live " + e.getKey() + " before=" + e.getValue() + " after=" + after;

            assertThat(run.stdout().lines().toList()).as(e.getKey()).anyMatch(l -> l.startsWith(expected));
            assertThat(tools.resolve(e.getKey())).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(e.getKey())));
        }
    }

    /// c4/d1 shape: a host already holding the live set is accepted and nothing is written.
    @Test
    void aHostAtTheLiveSet_isAccepted_andNothingIsWritten() throws Exception {
        var tools = host("h1");

        for (var f : List.of("bb-build",
                             "bb-queue-lib.sh",
                             "bb-queue",
                             "bb-tickets",
                             "bb-hold",
                             "bb-wait",
                             "bb-await",
                             "bb-netns-run",
                             "bb-portgroup.py",
                             "bb-mutate",
                             "bb-modules.py",
                             "bb-jbct-bootstrap",
                             "bb-cp-record",
                             "bb-test",
                             "bb-testcount",
                             "bb-co-gc",
                             "bb-result")) {
            Files.copy(OPS_BB.resolve(f), tools.resolve(f), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }

        var before = listing(tools);
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout().lines()).allMatch(l -> l.startsWith("unchanged "));
        assertThat(listing(tools)).isEqualTo(before);
    }

    /// bb-build calls bb-modules.py for --since: the helper must be on the host before the caller is replaced, so no host ever runs a bb-build that needs a missing one.
    @Test
    void bbModules_isInstalledBeforeBbBuild_andNamedAsPhaseOneAcceptsAbsentOrNew() throws Exception {
        host("h1");
        var run = install("builder@h1");
        var order = run.stdout().lines().map(l -> l.split(" ") [2]).toList();

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(order).contains("bb-modules.py", "bb-build");
        assertThat(order.indexOf("bb-modules.py")).isLessThan(order.indexOf("bb-build"));
    }

    @Test
    void aWrongBbModules_isRefused_namingAbsentAsAcceptedAndThePin_andWritesNothing() throws Exception {
        var tools = host("h1");

        Files.writeString(tools.resolve("bb-modules.py"), "a diverged modules helper\n");
        var before = listing(tools);
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(run.stdout().lines().toList()).containsExactly("refused builder@h1 bb-modules.py installed=" + BbFixtures.md5("a diverged modules helper\n".getBytes())
                                                                 + " expected=" + pin("BB_MODULES_PRE112") + "|" + pin("BB_MODULES_NEW"));
        assertThat(listing(tools)).isEqualTo(before);
    }

    /// The md5s every host held on 2026-11-21 (read by ssh md5sum on cloudbb-5 and bigboy-aether) are each accepted: the files that
    /// equal a NEW are unchanged, the ones that differ (bb-build, bb-portgroup.py; with #70 also bb-result, bb-queue-lib.sh, bb-queue) are replaced.
    /// Mutation: drop BB_BUILD_PRESINCE from accepted_of -> the live host is refused, exit 65, red.
    @Test
    void aHostHoldingTheLive20261121Files_isAcceptedForEveryFile() throws Exception {
        var live = java.util.Map.of("bb-build",
                                    "24183c7d359b4030faeef894bbe4ba52",
                                    "bb-queue-lib.sh",
                                    "2569b8af2cf8acc063024e553be66a93",
                                    "bb-queue",
                                    "9cb677b671867eecdf90c9514bbd0732",
                                    "bb-tickets",
                                    "8d34d9dc9ab2a4f867af863ec21be77e",
                                    "bb-jbct-bootstrap",
                                    "3e5396ecee48b99949456cf805df1e60",
                                    "bb-result",
                                    "2b99dd5c414175c4fd40a9836da76298",
                                    "bb-portgroup.py",
                                    "884caf3cf37b12cf5cf1d97e96f76a4c");
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.presince"));
        Files.write(tools.resolve("bb-portgroup.py"), prev("bb-portgroup.py.presince"));
        Files.write(tools.resolve("bb-result"), prev("bb-result.precp"));  // #70 changes these three too:
        Files.write(tools.resolve("bb-queue-lib.sh"), prev("bb-queue-lib.sh.preledger"));  // the host holds their live versions
        Files.write(tools.resolve("bb-queue"), prev("bb-queue.preledger"));
        Files.write(tools.resolve("bb-tickets"), prev("bb-tickets.pre189"));  // #189 changes bb-tickets: its 20261121 live version is the pre-189 one
        for (var e : live.entrySet()) {
            assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve(e.getKey())))).as(e.getKey())
                      .isEqualTo(e.getValue());
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
    }

    /// The bb-mutate before issue #97 (BB_MUTATE_PRE97: a batch credited from a build with failures) is an accepted source and is replaced, backed up under its md5.
    @Test
    void aHostRunningTheBbMutateBefore97_isUpdated() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-mutate"), prev("bb-mutate.pre97"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-mutate before=" + pin("BB_MUTATE_PRE97")
                                         + " after=" + pin("BB_MUTATE_NEW"));
        assertThat(tools.resolve("bb-mutate")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-mutate")));
        assertThat(tools.resolve("bb-mutate.bak-" + pin("BB_MUTATE_PRE97"))).hasBinaryContent(prev("bb-mutate.pre97"));
    }

    /// The bb-mutate of #98 (BB_MUTATE_PRE100: a solo build failing only unlisted tests reads SURVIVED, issue #100) is an accepted source: an
    /// install of it is pending on the hosts, so a host may hold either it or the pre-#97 tool. It is replaced, backed up under its md5.
    /// Mutation: drop BB_MUTATE_PRE100 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostRunningTheBbMutateBefore100_isUpdated() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-mutate"), prev("bb-mutate.pre100"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-mutate before=" + pin("BB_MUTATE_PRE100")
                                         + " after=" + pin("BB_MUTATE_NEW"));
        assertThat(tools.resolve("bb-mutate")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-mutate")));
        assertThat(tools.resolve("bb-mutate.bak-" + pin("BB_MUTATE_PRE100"))).hasBinaryContent(prev("bb-mutate.pre100"));
    }

    /// The bb-mutate of main before #135 (BB_MUTATE_PRE135: no ABORTED results.md for an exit before the first flush) is an accepted source and is
    /// replaced, backed up under its md5. Mutation: drop BB_MUTATE_PRE135 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostRunningTheBbMutateBefore135_isUpdated() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-mutate"), prev("bb-mutate.pre135"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-mutate before=" + pin("BB_MUTATE_PRE135")
                                         + " after=" + pin("BB_MUTATE_NEW"));
        assertThat(tools.resolve("bb-mutate")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-mutate")));
        assertThat(tools.resolve("bb-mutate.bak-" + pin("BB_MUTATE_PRE135"))).hasBinaryContent(prev("bb-mutate.pre135"));
    }

    /// The bb-mutate of main before #167 (BB_MUTATE_PRE167: no compile preflight, a constant `complete` marker) is an accepted source and is replaced,
    /// backed up under its md5. Mutation: drop BB_MUTATE_PRE167 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostRunningTheBbMutateBefore167_isUpdated() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-mutate"), prev("bb-mutate.pre167"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-mutate before=" + pin("BB_MUTATE_PRE167")
                                         + " after=" + pin("BB_MUTATE_NEW"));
        assertThat(tools.resolve("bb-mutate")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-mutate")));
        assertThat(tools.resolve("bb-mutate.bak-" + pin("BB_MUTATE_PRE167"))).hasBinaryContent(prev("bb-mutate.pre167"));
    }

    /// A stranger's bb-mutate is refused with the eight accepted pins named oldest first (OLD, PREVIA, PRE97, PRE100, PRE116, PRE135, PRE167, NEW), the order
    /// accepted_of defines, and nothing is written.
    @Test
    void aStrangersBbMutate_isRefused_namingTheEightPinsOldestFirst_andNothingIsWritten() throws Exception {
        var tools = host("h1");

        Files.writeString(tools.resolve("bb-mutate"), "someone else's mutation harness\n");
        var before = listing(tools);
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(run.stdout().lines().toList()).containsExactly("refused builder@h1 bb-mutate installed=" + BbFixtures.md5("someone else's mutation harness\n".getBytes())
                                                                 + " expected=" + pin("BB_MUTATE_OLD")
                                                                 + "|" + pin("BB_MUTATE_PREVIA")
                                                                 + "|" + pin("BB_MUTATE_PRE97")
                                                                 + "|" + pin("BB_MUTATE_PRE100")
                                                                 + "|" + pin("BB_MUTATE_PRE116")
                                                                 + "|" + pin("BB_MUTATE_PRE135")
                                                                 + "|" + pin("BB_MUTATE_PRE167")
                                                                 + "|" + pin("BB_MUTATE_PRE189")
                                                                 + "|" + pin("BB_MUTATE_NEW"));
        assertThat(listing(tools)).isEqualTo(before);
    }

    /// A host at main's install set after #70 (bb-build dafd74a3, bb-queue 6d96fab8, bb-queue-lib.sh e607b50f, bb-result f4505867, bb-wait d742e51d,
    /// with bb-cp-record, bb-test, bb-testcount, bb-hold, bb-await, bb-portgroup.py and bb-modules.py at their pins) is accepted for every file and
    /// upgraded to this change's run-identity set (#80). Mutation: drop BB_*_PRE80 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostAtTheMain70InstallSet_isAcceptedAndUpgraded() throws Exception {
        var live = java.util.Map.ofEntries(java.util.Map.entry("bb-build", "dafd74a3ea2fec81b1a3d39067422f6a"),
                                           java.util.Map.entry("bb-queue", "6d96fab85663b88fa2d0b9b0214d4b59"),
                                           java.util.Map.entry("bb-queue-lib.sh", "e607b50fda23b34c7468cd89d0e9f247"),
                                           java.util.Map.entry("bb-result", "f4505867d09a1b3946280944678757ba"),
                                           java.util.Map.entry("bb-wait", "d742e51de2f05b57a422143d0ef0ab01"),
                                           java.util.Map.entry("bb-cp-record", "3a75a8750a940c983170a43c6c8611b0"),
                                           java.util.Map.entry("bb-test", "4a3022874afe57bbaea792a53c063f7e"),
                                           java.util.Map.entry("bb-testcount", "7ef8a4c3eba2a517146eed6d7ac31511"),
                                           java.util.Map.entry("bb-hold", "c8c6947d1de945e38c5cf08f8448dae9"),
                                           java.util.Map.entry("bb-await", "c170d09c8d379f16849fc59ea094a72d"),
                                           java.util.Map.entry("bb-portgroup.py", "8ad1c6dbe2044f984814c2b19645c48b"),
                                           java.util.Map.entry("bb-modules.py", "9c668381f2a161c24a9b5d55cccc4945"));
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.pre80"));
        Files.write(tools.resolve("bb-queue"), prev("bb-queue.pre80"));
        Files.write(tools.resolve("bb-queue-lib.sh"), prev("bb-queue-lib.sh.pre80"));
        Files.write(tools.resolve("bb-result"), prev("bb-result.pre80"));
        Files.write(tools.resolve("bb-wait"), prev("bb-wait.pre80"));
        Files.write(tools.resolve("bb-test"), prev("bb-test.pre76"));
        Files.write(tools.resolve("bb-hold"), prev("bb-hold.pre90"));
        Files.write(tools.resolve("bb-await"), prev("bb-await.pre90"));
        Files.write(tools.resolve("bb-modules.py"), prev("bb-modules.py.pre112"));
        for (var e : live.entrySet()) {
            assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve(e.getKey())))).as(e.getKey())
                      .isEqualTo(e.getValue());
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
        for (var f : List.of("bb-build", "bb-queue", "bb-queue-lib.sh", "bb-result", "bb-wait", "bb-test")) {
            assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve(f)))).as(f)
                      .isEqualTo(BbFixtures.md5(OPS_BB.resolve(f)));
        }
    }

    /// A host at main's install set after #81 (bb-build 2f349b86 and bb-test 4a302287, whose launch writes its fields into the queue;
    /// bb-netns-run bf05b7c5, the whole $HOME rw; every other file at its pin) is accepted for every file and upgraded to this change's
    /// launch-fields set (#76). Mutation: drop BB_BUILD_PRE76 or BB_TEST_PRE76 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostAtTheMain81InstallSet_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.pre76"));
        Files.write(tools.resolve("bb-test"), prev("bb-test.pre76"));
        Files.write(tools.resolve("bb-netns-run"), prev("bb-netns-run.premounts"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo("2f349b869a02dcfec552ab0b8b1f972c");
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-test")))).isEqualTo("4a3022874afe57bbaea792a53c063f7e");
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-netns-run")))).isEqualTo("bf05b7c51c2f7863ee685a195273e195");
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused")
                  .contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRE76")
                           + " after=" + pin("BB_BUILD_NEW"),
                            "installed builder@h1 bb-test before=" + pin("BB_TEST_PRE76")
                           + " after=" + pin("BB_TEST_NEW"));
        for (var f : List.of("bb-build", "bb-test", "bb-netns-run")) {
            assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve(f)))).as(f)
                      .isEqualTo(BbFixtures.md5(OPS_BB.resolve(f)));
        }
    }

    /// A host at main's install set after #85 (bb-build ad84d8ec: an rc-0 run whose selected class ran 0 testcases stays rc 0; every other
    /// file at its pin) is accepted and upgraded to this change's zero-testcase refusal (#86). Mutation: drop BB_BUILD_PRE86 from accepted_of
    /// or BB_TEST_PRE86 -> the host is refused, exit 65, red.
    @Test
    void aHostAtTheMain85InstallSet_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.pre86"));
        Files.write(tools.resolve("bb-test"), prev("bb-test.pre86"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo("ad84d8ec0f36096b0de9b4f29142f730");
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-test")))).isEqualTo("13f8e8c9a2e098dbf67cc478cf4e8928");
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused")
                  .contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRE86")
                           + " after=" + pin("BB_BUILD_NEW"),
                            "installed builder@h1 bb-test before=" + pin("BB_TEST_PRE86")
                           + " after=" + pin("BB_TEST_NEW"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-build")));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-test")))).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-test")));
    }

    /// A host at main's install set after #91 (bb-build 12f2c9b5: the waiter passes reap's count to pick, still no zero-testcase refusal;
    /// bb-test 13f8e8c9; every other file at its pin) is accepted and upgraded to this change's zero-testcase refusal (#86).
    /// Mutation: drop BB_BUILD_PRE91 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostAtTheMain91InstallSet_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.pre91"));
        Files.write(tools.resolve("bb-test"), prev("bb-test.pre86"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo("12f2c9b52c09724be2a07e8058bc6a43");
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-test")))).isEqualTo("13f8e8c9a2e098dbf67cc478cf4e8928");
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused")
                  .contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRE91")
                           + " after=" + pin("BB_BUILD_NEW"),
                            "installed builder@h1 bb-test before=" + pin("BB_TEST_PRE86")
                           + " after=" + pin("BB_TEST_NEW"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-build")));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-test")))).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-test")));
    }

    /// A host holding main's bb-build before #102 (0b01f352: the args guards pipe printf into grep -q) is accepted and upgraded.
    /// Mutation: drop BB_BUILD_PRE102 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostAtTheMain102InstallSet_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-build"), prev("bb-build.pre102"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo("0b01f3522843051950e95ba6e52ec5e3");
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused")
                  .contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRE102")
                           + " after=" + pin("BB_BUILD_NEW"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-build")));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PRE102"))).hasBinaryContent(prev("bb-build.pre102"));
    }

    /// A host holding main's bb-build and bb-modules.py before #112 (b10f1e00 / 9c668381: no -pl-without-am submit check) is accepted and upgraded.
    /// Mutation: drop BB_BUILD_PRE112 or BB_MODULES_PRE112 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostAtTheMain112InstallSet_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-build"), prev("bb-build.pre112"));
        Files.write(tools.resolve("bb-modules.py"), prev("bb-modules.py.pre112"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo("b10f1e002113eafa50a05b8f4fe58eae");
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-modules.py")))).isEqualTo("9c668381f2a161c24a9b5d55cccc4945");
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused")
                  .contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRE112")
                           + " after=" + pin("BB_BUILD_NEW"))
                  .contains("installed builder@h1 bb-modules.py before=" + pin("BB_MODULES_PRE112")
                           + " after=" + pin("BB_MODULES_NEW"));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-build")))).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-build")));
        assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve("bb-modules.py")))).isEqualTo(BbFixtures.md5(OPS_BB.resolve("bb-modules.py")));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PRE112"))).hasBinaryContent(prev("bb-build.pre112"));
        assertThat(tools.resolve("bb-modules.py.bak-" + pin("BB_MODULES_PRE112"))).hasBinaryContent(prev("bb-modules.py.pre112"));
    }

    /// A host holding main's bb-queue-lib.sh, bb-build and bb-mutate before #116 (no order_at=) is accepted for all three and upgraded.
    /// Mutation: drop BB_LIB_PRE116, BB_BUILD_PRE116 or BB_MUTATE_PRE116 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostAtTheInstallSetBefore116_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");
        var pins = Map.of("bb-queue-lib.sh", "BB_LIB", "bb-build", "BB_BUILD", "bb-mutate", "BB_MUTATE");

        for (var file : pins.keySet()) {
            Files.write(tools.resolve(file), prev(file + ".pre116"));
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
        for (var file : pins.keySet()) {
            var old = pin(pins.get(file) + "_PRE116");

            assertThat(run.stdout()).contains("installed builder@h1 " + file + " before=" + old + " after=" + pin(pins.get(file) + "_NEW"));
            assertThat(tools.resolve(file)).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(file)));
            assertThat(tools.resolve(file + ".bak-" + old)).hasBinaryContent(prev(file + ".pre116"));
        }
    }

    /// A host holding main's bb-queue-lib.sh from before #130 (no queue claims to come) is accepted and upgraded; its .bak file is the old lib.
    /// Mutation: drop BB_LIB_PRE130 from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostWithTheLibBefore130_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-queue-lib.sh"), prev("bb-queue-lib.sh.pre130"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
        assertThat(run.stdout()).contains("installed builder@h1 bb-queue-lib.sh before=" + pin("BB_LIB_PRE130") + " after=" + pin("BB_LIB_NEW"));
        assertThat(tools.resolve("bb-queue-lib.sh")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-queue-lib.sh")));
        assertThat(tools.resolve("bb-queue-lib.sh.bak-" + pin("BB_LIB_PRE130"))).hasBinaryContent(prev("bb-queue-lib.sh.pre130"));
    }

    /// #164: a host holding main's bb-build and bb-queue-lib.sh from before the bound runner stopped signalling the waiter's helper processes (their BB_*_PRE164 pins) is accepted and upgraded; each .bak file is the old file.
    /// Mutation: drop BB_BUILD_PRE164 or BB_LIB_PRE164 from accepted_of -> that file is refused, exit 65, red.
    @Test
    void aHostWithTheBuildAndLibBefore164_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-build"), prev("bb-build.pre164"));
        Files.write(tools.resolve("bb-queue-lib.sh"), prev("bb-queue-lib.sh.pre164"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
        assertThat(run.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRE164") + " after=" + pin("BB_BUILD_NEW"));
        assertThat(run.stdout()).contains("installed builder@h1 bb-queue-lib.sh before=" + pin("BB_LIB_PRE164") + " after=" + pin("BB_LIB_NEW"));
        assertThat(tools.resolve("bb-build")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-build")));
        assertThat(tools.resolve("bb-queue-lib.sh")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-queue-lib.sh")));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PRE164"))).hasBinaryContent(prev("bb-build.pre164"));
        assertThat(tools.resolve("bb-queue-lib.sh.bak-" + pin("BB_LIB_PRE164"))).hasBinaryContent(prev("bb-queue-lib.sh.pre164"));
    }

    /// #189: a host holding main's bb-build, bb-queue-lib.sh, bb-result, bb-mutate, bb-tickets and bb-test from before the report directories were
    /// defined once (their BB_*_PRE189 pins) is accepted and upgraded; each .bak file is the old file.
    /// Mutation: drop any BB_*_PRE189 (the six) from accepted_of -> that file is refused, exit 65, red.
    @Test
    void aHostWithTheSixToolsBeforeTheReportDirectoryDefinition_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");
        var six = List.of(new String[] {"bb-build", "BB_BUILD"},
                           new String[] {"bb-queue-lib.sh", "BB_LIB"},
                           new String[] {"bb-result", "BB_RESULT"},
                           new String[] {"bb-mutate", "BB_MUTATE"},
                           new String[] {"bb-tickets", "BB_TICKETS"},
                           new String[] {"bb-test", "BB_TEST"});

        for (var t : six) {
            Files.write(tools.resolve(t[0]), prev(t[0] + ".pre189"));
        }
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
        for (var t : six) {
            assertThat(run.stdout()).contains("installed builder@h1 " + t[0] + " before=" + pin(t[1] + "_PRE189") + " after=" + pin(t[1] + "_NEW"));
            assertThat(tools.resolve(t[0])).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve(t[0])));
            if (!t[0].equals("bb-tickets")) {   // the installer keeps no .bak of bb-tickets
                assertThat(tools.resolve(t[0] + ".bak-" + pin(t[1] + "_PRE189"))).hasBinaryContent(prev(t[0] + ".pre189"));
            }
        }
    }

    /// S0A: a host holding main's bb-build, bb-queue-lib.sh and bb-hold from before the CLOSED-V2 refusal (their BB_*_PRES0A pins) is accepted and upgraded; each .bak file is the old file.
    /// Mutation: drop BB_BUILD_PRES0A, BB_LIB_PRES0A or BB_HOLD_PRES0A from accepted_of -> that file is refused, exit 65, red.
    @Test
    void aHostWithTheBuildLibAndHoldBeforeS0A_isAcceptedAndUpgraded() throws Exception {
        var tools = host("h1");

        Files.write(tools.resolve("bb-build"), prev("bb-build.pres0a"));
        Files.write(tools.resolve("bb-queue-lib.sh"), prev("bb-queue-lib.sh.pres0a"));
        Files.write(tools.resolve("bb-hold"), prev("bb-hold.pres0a"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
        assertThat(run.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PRES0A") + " after=" + pin("BB_BUILD_NEW"));
        assertThat(run.stdout()).contains("installed builder@h1 bb-queue-lib.sh before=" + pin("BB_LIB_PRES0A") + " after=" + pin("BB_LIB_NEW"));
        assertThat(run.stdout()).contains("installed builder@h1 bb-hold before=" + pin("BB_HOLD_PRES0A") + " after=" + pin("BB_HOLD_NEW"));
        assertThat(tools.resolve("bb-build")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-build")));
        assertThat(tools.resolve("bb-queue-lib.sh")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-queue-lib.sh")));
        assertThat(tools.resolve("bb-hold")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-hold")));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PRES0A"))).hasBinaryContent(prev("bb-build.pres0a"));
        assertThat(tools.resolve("bb-queue-lib.sh.bak-" + pin("BB_LIB_PRES0A"))).hasBinaryContent(prev("bb-queue-lib.sh.pres0a"));
        assertThat(tools.resolve("bb-hold.bak-" + pin("BB_HOLD_PRES0A"))).hasBinaryContent(prev("bb-hold.pres0a"));
    }

    /// #116: the lib goes first, then bb-build, then bb-mutate (the last of all files), and the .bak files put back in the reverse order give back
    /// the host before the install, so a host only ever holds the mixes [BbMutateOrderIT] pins as free of leaks. The order is read from
    /// what the install printed, not from FILES.
    /// Mutation: move bb-mutate before bb-build in FILES -> the order assertion is red.
    @Test
    void theLibIsInstalledBeforeBbBuild_andBbMutateLast_andTheReverseRollbackRestoresTheHost() throws Exception {
        var tools = host("h1");
        var pins = Map.of("bb-queue-lib.sh", "BB_LIB", "bb-build", "BB_BUILD", "bb-mutate", "BB_MUTATE");

        for (var file : pins.keySet()) {
            Files.write(tools.resolve(file), prev(file + ".pre116"));
        }

        var run = install("builder@h1");
        var order = run.stdout()
                       .lines()
                       .filter(line -> line.startsWith("installed "))
                       .map(line -> line.split(" ") [2])
                       .toList();

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(order.stream().filter(pins::containsKey)).containsExactly("bb-queue-lib.sh", "bb-build", "bb-mutate");
        assertThat(order.getLast()).isEqualTo("bb-mutate");
        assertThat(Files.readString(INSTALL).replace("\n#   ", " ")).contains("a rollback from the .bak files goes in the reverse order: bb-mutate, bb-build, lib");
        for (var file : List.of("bb-mutate", "bb-build", "bb-queue-lib.sh")) {
            Files.copy(tools.resolve(file + ".bak-" + pin(pins.get(file) + "_PRE116")),
                       tools.resolve(file),
                       java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            assertThat(tools.resolve(file)).hasBinaryContent(prev(file + ".pre116"));
        }
    }

    /// A host after the owner's install-bb-79.sh (#63 + #79: bb-build 2810f93c, bb-portgroup.py and bb-modules.py at main's
    /// values) and still on the pre-#70 bb-result, bb-queue-lib.sh, bb-queue is accepted for every file and is updated.
    /// Mutation: drop BB_BUILD_PRESESSION from accepted_of -> the post-install host is refused, red.
    @Test
    void aHostAfterTheInstallOf79_isAcceptedForEveryFile() throws Exception {
        var live = java.util.Map.of("bb-build",
                                    "2810f93c875ad9a106c2cda284babb81",
                                    "bb-queue-lib.sh",
                                    "2569b8af2cf8acc063024e553be66a93",
                                    "bb-queue",
                                    "9cb677b671867eecdf90c9514bbd0732",
                                    "bb-result",
                                    "2b99dd5c414175c4fd40a9836da76298",
                                    "bb-portgroup.py",
                                    "8ad1c6dbe2044f984814c2b19645c48b",
                                    "bb-modules.py",
                                    "9c668381f2a161c24a9b5d55cccc4945");
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.presession"));
        Files.write(tools.resolve("bb-result"), prev("bb-result.precp"));
        Files.write(tools.resolve("bb-queue-lib.sh"), prev("bb-queue-lib.sh.preledger"));
        Files.write(tools.resolve("bb-queue"), prev("bb-queue.preledger"));
        Files.write(tools.resolve("bb-modules.py"), prev("bb-modules.py.pre112"));
        for (var e : live.entrySet()) {
            assertThat(BbFixtures.md5(Files.readAllBytes(tools.resolve(e.getKey())))).as(e.getKey())
                      .isEqualTo(e.getValue());
        }

        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).doesNotContain("refused");
    }

    /// The bb-build of 2026-11-21 05:18 (#63, BB_BUILD_PREFIELDS, before the session-fields fix #75) is an accepted source and is replaced, backed up under its md5.
    /// Mutation: drop BB_BUILD_PREFIELDS from accepted_of -> the host is refused, exit 65, red.
    @Test
    void aHostRunningThePreFieldsBuild_isUpdated() throws Exception {
        var tools = host("h1");

        assertThat(install("builder@h1").rc()).isZero();
        Files.write(tools.resolve("bb-build"), prev("bb-build.prefields"));
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(run.stdout()).contains("installed builder@h1 bb-build before=" + pin("BB_BUILD_PREFIELDS")
                                         + " after=" + pin("BB_BUILD_NEW"));
        assertThat(tools.resolve("bb-build.bak-" + pin("BB_BUILD_PREFIELDS"))).hasBinaryContent(prev("bb-build.prefields"));
    }

    @Test
    void anExistingBakOfThatName_isKept() throws Exception {
        var tools = host("h1");

        Files.writeString(tools.resolve("bb-build.bak-" + BbFixtures.BB_BUILD_OLD), "owner's own backup\n");
        var run = install("builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isZero();
        assertThat(tools.resolve("bb-build.bak-" + BbFixtures.BB_BUILD_OLD)).hasContent("owner's own backup\n");
        assertThat(tools.resolve("bb-build")).hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-build")));
    }

    @Test
    void oneMismatchedTarget_refusesAll_andWritesNothingAnywhere() throws Exception {
        var good = host("h1");
        var diverged = host("h2");

        Files.writeString(diverged.resolve("bb-build"), "a diverged copy\n");
        var goodBefore = listing(good);
        var divergedBefore = listing(diverged);
        var run = install("builder@h1", "builder@h2");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(run.stdout().lines().toList()).containsExactly("refused builder@h2 bb-build installed=" + BbFixtures.md5("a diverged copy\n".getBytes())
                                                                 + " expected=" + BbFixtures.BB_BUILD_OLD
                                                                 + "|a1100c916b866ad3716bc4095ddb1991|cae49573d06f632d3081f7d5be1e9b66|" + pin("BB_BUILD_LIVE")
                                                                 + "|" + pin("BB_BUILD_PRE31")
                                                                 + "|" + pin("BB_BUILD_PRERC")
                                                                 + "|" + pin("BB_BUILD_PREVIA")
                                                                 + "|" + pin("BB_BUILD_PREMEM")
                                                                 + "|" + pin("BB_BUILD_PRECAP")
                                                                 + "|" + pin("BB_BUILD_PREJBCT")
                                                                 + "|" + pin("BB_BUILD_PREHELP")
                                                                 + "|" + pin("BB_BUILD_PRESINCE")
                                                                 + "|" + pin("BB_BUILD_PREFIELDS")
                                                                 + "|" + pin("BB_BUILD_PRESESSION")
                                                                 + "|" + pin("BB_BUILD_PRE80")
                                                                 + "|" + pin("BB_BUILD_PRE76")
                                                                 + "|" + pin("BB_BUILD_PRE86")
                                                                 + "|" + pin("BB_BUILD_PRE90")
                                                                 + "|" + pin("BB_BUILD_PRE91")
                                                                 + "|" + pin("BB_BUILD_PRE102")
                                                                 + "|" + pin("BB_BUILD_PRE112")
                                                                 + "|" + pin("BB_BUILD_PRE116")
                                                                 + "|" + pin("BB_BUILD_PRE133")
                                                                 + "|" + pin("BB_BUILD_PRE131")
                                                                 + "|" + pin("BB_BUILD_PRE164")
                                                                 + "|" + pin("BB_BUILD_PRES0A")
                                                                 + "|" + pin("BB_BUILD_PRE189")
                                                                 + "|" + pin("BB_BUILD_NEW"));
        assertThat(listing(good)).isEqualTo(goodBefore);
        assertThat(listing(diverged)).isEqualTo(divergedBefore);
        assertThat(sshCalls()).as("phase 1 only: one probe per target").hasSize(2);
        assertThat(sshCalls()).allMatch(call -> call.endsWith("bash -s"));
    }

    @Test
    void everyMismatch_ofEveryFile_isNamed() throws Exception {
        var h1 = host("h1");

        Files.writeString(h1.resolve("bb-queue-lib.sh"), "other lib\n");
        Files.writeString(h1.resolve("bb-tickets"), "someone else's tickets\n");
        Files.writeString(h1.resolve("bb-queue"), "unrelated tool\n");
        Files.writeString(h1.resolve("bb-hold"), "a hold of its own\n");
        var h2 = host("h2");

        Files.delete(h2.resolve("bb-build"));
        var run = install("builder@h1", "builder@h2");

        assertThat(run.rc()).isEqualTo(65);
        assertThat(run.stdout()
                      .lines()
                      .map(line -> line.replaceAll("installed=[0-9a-z]+", "installed=X")
                                       .replaceAll("expected=[0-9a-f|]+", "expected=Y"))
                      .toList()).containsExactly("refused builder@h1 bb-queue-lib.sh installed=X expected=Y",
                                                 "refused builder@h1 bb-queue installed=X expected=Y",
                                                 "refused builder@h1 bb-tickets installed=X expected=Y",
                                                 "refused builder@h1 bb-hold installed=X expected=Y",
                                                 "refused builder@h2 bb-build installed=X expected=Y");
        assertThat(run.stdout()).contains("bb-build installed=absent");
        assertThat(run.stdout()).as("every accepted pin is named")
                  .contains("bb-queue-lib.sh installed=" + BbFixtures.md5("other lib\n".getBytes())
                           + " expected=" + BbFixtures.BB_LIB_OLD
                           + "|621b2252c3da05e7dd1161d076908864|" + pin("BB_LIB_PRERC")
                           + "|" + pin("BB_LIB_PREMEM")
                           + "|" + pin("BB_LIB_PRECAP")
                           + "|" + pin("BB_LIB_PREOFFQ")
                           + "|" + pin("BB_LIB_PRELEDGER")
                           + "|" + pin("BB_LIB_PRE80")
                           + "|" + pin("BB_LIB_PRE88")
                           + "|" + pin("BB_LIB_PRE90")
                           + "|" + pin("BB_LIB_PRE116")
                           + "|" + pin("BB_LIB_PRE130")
                           + "|" + pin("BB_LIB_PRE164")
                           + "|" + pin("BB_LIB_PRES0A")
                           + "|" + pin("BB_LIB_PRE189")
                           + "|" + pin("BB_LIB_PRESNAP")
                           + "|" + pin("BB_LIB_NEW"))
                  .contains("bb-queue installed=" + BbFixtures.md5("unrelated tool\n".getBytes())
                           + " expected=" + BbFixtures.BB_QUEUE_OLD
                           + "|a04b7be02f840d4f1e2bd19c54c52b3f|" + pin("BB_QUEUE_LIVE")
                           + "|" + pin("BB_QUEUE_PRE31")
                           + "|" + pin("BB_QUEUE_PRERC")
                           + "|" + pin("BB_QUEUE_PREVIA")
                           + "|" + pin("BB_QUEUE_PREMEM")
                           + "|" + pin("BB_QUEUE_PRECAP")
                           + "|" + pin("BB_QUEUE_PREOFFQ")
                           + "|" + pin("BB_QUEUE_PRELEDGER")
                           + "|" + pin("BB_QUEUE_PRE80")
                           + "|" + pin("BB_QUEUE_PRE90")
                           + "|" + pin("BB_QUEUE_NEW"));
    }

    @Test
    void aFileChangedBetweenPhases_isNotReplaced_andTheNewFileIsRemoved() throws Exception {
        var tools = host("h1");
        var run = install(INSTALL,
                          Map.of("SHIM_BEFORE_BUILD",
                                 dir.resolve("raced").toString()),
                          "builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(Files.readString(tools.resolve("bb-build"))).endsWith("# changed behind the install's back\n");
        assertThat(BbFixtures.md5(tools.resolve("bb-build"))).isNotEqualTo(pin("BB_BUILD_NEW"));
        assertThat(tools.resolve("bb-build.new")).doesNotExist();
        assertThat(tools.resolve("bb-build.bak-" + BbFixtures.BB_BUILD_OLD)).doesNotExist();
        assertThat(tools.resolve("bb-tickets")).as("the file moved before the race stays, whole")
                  .hasBinaryContent(Files.readAllBytes(OPS_BB.resolve("bb-tickets")));
    }

    @Test
    void aTruncatedPayload_isRefusedAsAPayloadMismatch_andNothingIsReplaced() throws Exception {
        var tools = host("h1");
        var before = listing(tools);
        var run = install(INSTALL, Map.of("SHIM_TRUNCATE", "1"), "builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(run.stderr()).contains("refused: payload md5 mismatch after transfer (bb-build on builder@h1)")
                  .doesNotContain("re-check");
        assertThat(tools.resolve("bb-build.new")).doesNotExist();
        assertThat(BbFixtures.md5(tools.resolve("bb-build"))).isEqualTo(oldBuildMd5);
        assertThat(listing(tools).stream().filter(l -> l.startsWith("bb-build ")).toList()).isEqualTo(before.stream()
                                                                                                            .filter(l -> l.startsWith("bb-build "))
                                                                                                            .toList());
    }

    @Test
    void aLocalFileNotAtThePin_isRefused_withoutAnySshCall() throws Exception {
        host("h1");
        var copy = Files.createDirectories(dir.resolve("checkout/ops/bb"));

        for (var name : List.of("bb-build",
                                "bb-tickets",
                                "bb-queue-lib.sh",
                                "bb-queue",
                                "bb-hold",
                                "bb-wait",
                                "bb-await",
                                "bb-netns-run",
                                "bb-portgroup.py",
                                "bb-modules.py",
                                "bb-jbct-bootstrap",
                                "bb-result",
                                "bb-co-gc",
                                "bb-mutate",
                                "bb-cp-record",
                                "bb-test",
                                "bb-testcount",
                                "install-bb-fields.sh")) {
            Files.copy(OPS_BB.resolve(name), copy.resolve(name));
        }

        Files.writeString(copy.resolve("bb-build"),
                          Files.readString(copy.resolve("bb-build")) + "# edited after review\n");
        var run = install(copy.resolve("install-bb-fields.sh"), Map.of(), "builder@h1");

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isEqualTo(65);
        assertThat(run.stderr()).contains("local file is not the reviewed one");
        assertThat(sshCalls()).isEmpty();
    }

    @Test
    void anUnreachableTarget_isExit69_andNothingIsWritten() throws Exception {
        var tools = host("h1");

        host("h2");
        var before = listing(tools);
        var run = install(INSTALL, Map.of("SHIM_DOWN", "builder@h2"), "builder@h1", "builder@h2");

        assertThat(run.rc()).isEqualTo(69);
        assertThat(listing(tools)).isEqualTo(before);
    }

    @Test
    void aBadTarget_isUsageExit2_beforeAnySsh() throws Exception {
        var run = install("builder@h1;id");
        var noUser = install("192.0.2.10");

        assertThat(List.of(run.rc(), noUser.rc())).containsOnly(2);
        assertThat(sshCalls()).isEmpty();
    }

    /// There is no default host: a public script must not carry one, and an install must never go to a host nobody named.
    @Test
    void noTarget_isUsageExit2_beforeAnySsh() throws Exception {
        var run = install();

        assertThat(run.rc()).isEqualTo(2);
        assertThat(run.stderr()).contains("no default host");
        assertThat(sshCalls()).isEmpty();
    }

    /// Without the test seam the ssh key is the host config's; with no key configured nothing is reached (exit 78).
    @Test
    void realSsh_withoutAConfiguredKey_isExit78_beforeAnySsh() throws Exception {
        var env = new HashMap<String, String>();

        env.put("PATH", System.getenv("PATH"));
        env.put("HOME",
                dir.resolve("mac-home").toString());
        var run = BbFixtures.run(new ArrayList<>(List.of("bash", INSTALL.toString(), "builder@h1")),
                                 env,
                                 null,
                                 null);

        assertThat(run.rc()).isEqualTo(78);
        assertThat(run.stderr()).contains("no ssh key");
        assertThat(sshCalls()).isEmpty();
    }

    private BbFixtures.Outcome realSshInstall(String hostsText) throws Exception {
        var macHome = dir.resolve("mac-home");

        Files.writeString(Files.createDirectories(macHome.resolve(".config/bb-temper")).resolve("hosts"),
                          hostsText);
        var bin = Files.createDirectories(dir.resolve("fake-bin"));

        BbFixtures.executable(bin.resolve("ssh"),
                              "#!/bin/bash\necho \"$*\" >> \"" + dir.resolve("real-ssh.log") + "\"\nexit 255\n");
        var env = new HashMap<String, String>();

        env.put("PATH", bin + ":" + System.getenv("PATH"));
        env.put("HOME", macHome.toString());

        return BbFixtures.run(new ArrayList<>(List.of("bash", INSTALL.toString(), "builder@h1")),
                              env,
                              null,
                              null);
    }

    /// A hosts file saved with CRLF line ends gives the same ssh key as the LF one: the \r is never part of the path.
    @Test
    void aCrlfHostConfig_givesTheSameKeyAsTheLfOne() throws Exception {
        var run = realSshInstall("key ~/.ssh/k\r\nhost h1 builder@h1 - - auto\r\n");

        assertThat(run.rc()).as(run.stderr()).isEqualTo(69);
        assertThat(Files.readString(dir.resolve("real-ssh.log"))).contains("-i " + dir.resolve("mac-home")
                                                                          + "/.ssh/k -o BatchMode=yes")
                  .doesNotContain("\r");
    }

    /// Two `key` lines are malformed even when they name the same path: exit 78 naming the second line, before any ssh.
    @Test
    void aRepeatedKeyLine_isExit78_naming_theLine() throws Exception {
        var run = realSshInstall("key ~/.ssh/k\nkey ~/.ssh/k\nhost h1 builder@h1 - - auto\n");

        assertThat(run.rc()).isEqualTo(78);
        assertThat(run.stderr()).contains("line 2: key is listed twice");
        assertThat(dir.resolve("real-ssh.log")).doesNotExist();
    }
}
