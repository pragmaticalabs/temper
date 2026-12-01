package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// temper v2 stage S0A, the census (CTO ruling, amendment 1): [ClosedV2Scan] lists every code path in `ops/` and `temper-*` main sources
/// that creates a ticket file in a queue's `waiting/` or `running/`, or runs v1 work without one (`bb-build-direct`, maven from an `ops/bb`
/// tool), and FAILS when a path is not on its pinned list or is on it but calls no `closed_v2` before its write.
/// [#theRealTree_hasNoUnlistedAndNoUnguardedEntrance] is the gate; every other row feeds the scan a copy of the real `ops/` with ONE edit and
/// requires it to find that edit (a scan that cannot go red proves nothing): (a) a new `printf ... > "$Q/waiting/$X"` in another tool,
/// (b) the same write through an alias variable, (c) a listed site whose check call was deleted (bb-build, bb-hold, BB_QUEUE=0), plus the check
/// placed after the write or outside the lock, a new direct launch, a new maven launch, a Java writer. Limits: see [ClosedV2Scan].
class BbClosedV2ScanIT {
    private static final Path ROOT = BbFixtures.OPS_BB.getParent().getParent();

    @TempDir
    Path dir;

    private Path copy;

    @BeforeEach
    void copyOps() throws IOException {
        copy = Files.createDirectories(dir.resolve("tree"));
        try (Stream<Path> all = Files.walk(ROOT.resolve("ops"))) {
            for (var source : all.toList()) {
                var target = copy.resolve(ROOT.relativize(source).toString());

                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target);
                }
            }
        }
    }

    private Path tool(String name) {
        return copy.resolve("ops/bb").resolve(name);
    }

    private void edit(String name, String from, String to) throws IOException {
        var text = Files.readString(tool(name));

        assertThat(text).as(name + " holds the text the edit replaces").contains(from);
        Files.writeString(tool(name), text.replace(from, to));
    }

    private void append(String name, String text) throws IOException {
        Files.writeString(tool(name), Files.readString(tool(name)) + text);
    }

    private List<String> found() throws IOException {
        return ClosedV2Scan.problems(copy);
    }

    // ---- the gate -------------------------------------------------------------------------------------------------------------
    @Test
    void theRealTree_hasNoUnlistedAndNoUnguardedEntrance() throws Exception {
        assertThat(ClosedV2Scan.problems(ROOT)).isEmpty();
    }

    @Test
    void theCopyTheEditRowsUse_isCleanBeforeAnyEdit() throws Exception {
        assertThat(found()).as("control: the rows below go red from their edit alone").isEmpty();
    }

    @Test
    void theScan_seesTheTwoEnqueueSitesTheBriefNames() throws Exception {
        var sites = ClosedV2Scan.sites(ROOT).stream().filter(s -> s.kind() == ClosedV2Scan.Kind.WRITE).map(ClosedV2Scan.Site::file).toList();

        assertThat(sites).containsExactlyInAnyOrder("ops/bb/bb-build", "ops/bb/bb-hold");
    }

    // ---- breaking input (a): a new write, any form ------------------------------------------------------------------------------
    @Test
    void aNewWriteToWaiting_inAnotherOpsBbTool_isFound() throws Exception {
        append("bb-await", "\nprintf 'id=%s\\n' \"$X\" > \"$Q/waiting/$X\"\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-await") && p.contains("WRITE"));
    }

    @Test
    void aNewWriteToRunning_throughTee_isFound() throws Exception {
        append("bb-await", "\nprintf 'id=x\\n' | tee \"$Q/running/$X\"\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-await") && p.contains("WRITE"));
    }

    @Test
    void aNewWriteToWaiting_inANewToolOutsideOpsBb_isFound() throws Exception {
        Files.writeString(copy.resolve("ops/seed-extra.sh"), "#!/bin/sh\nprintf 'id=x\\n' > \"$HOME/work/queue/waiting/$X\"\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/seed-extra.sh") && p.contains("WRITE"));
    }

    @Test
    void aSecondWriteInAListedTool_isFound() throws Exception {
        append("bb-hold", "\nprintf 'id=x\\n' > \"$T\"\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-hold") && p.contains("pins 1"));
    }

    // ---- fix round 1 (F7): blind spots that lay inside the scan's stated limits ------------------------------------------------------
    @Test
    void aNewWriteToWaiting_throughDd_isFound() throws Exception {
        append("bb-await", "\nprintf x | dd of=\"$Q/waiting/$X\" 2>/dev/null\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-await") && p.contains("WRITE"));
    }

    @Test
    void aReadFromWaiting_throughDd_isNotAFinding() throws Exception {
        append("bb-await", "\ndd if=\"$Q/waiting/$X\" of=/dev/null 2>/dev/null\n");

        assertThat(found()).isEmpty();
    }

    @Test
    void aJavaProcessLaunch_namingAWaitingPath_isFound() throws Exception {
        var java = Files.createDirectories(copy.resolve("temper-x/src/main/java"));

        Files.writeString(java.resolve("ShellEnqueue.java"),
                          "class ShellEnqueue { void go() throws Exception { new ProcessBuilder(\"sh\", \"-c\", \"touch ~/work/queue/waiting/x\").start(); } }\n");

        assertThat(found()).anyMatch(p -> p.contains("ShellEnqueue.java") && p.contains("waiting"));
    }

    @Test
    void aCheckCallNeutered_withOrTrue_isFound() throws Exception {
        edit("bb-build", "closed_v2 && exit 77   # CLOSED-V2 (S0A", "closed_v2 || true   # CLOSED-V2 (S0A");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-build") && p.contains("no closed_v2 call between the queue lock"));
    }

    // ---- breaking input (b): the same write through an alias variable -----------------------------------------------------------
    @Test
    void aNewWrite_throughAnAliasVariable_isFound() throws Exception {
        append("bb-await", "\nW=$Q/waiting\nprintf 'id=x\\n' > \"$W/$ID\"\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-await") && p.contains("WRITE"));
    }

    @Test
    void aNewWrite_throughAnAliasOfAnAlias_isFound() throws Exception {
        append("bb-await", "\nW=\"${Q}/waiting\"\nV=$W/sub\nprintf 'id=x\\n' > \"$V/$ID\"\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-await") && p.contains("WRITE"));
    }

    // ---- breaking input (c): a listed site whose check call was deleted --------------------------------------------------------
    @Test
    void theBbBuildSite_withItsCheckDeleted_isFound() throws Exception {
        edit("bb-build", "closed_v2 && exit 77   # CLOSED-V2 (S0A", "# CLOSED-V2 (S0A");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-build") && p.contains("no closed_v2 call between the queue lock"));
    }

    @Test
    void theBbHoldSite_withItsCheckDeleted_isFound() throws Exception {
        edit("bb-hold", "closed_v2 && finish 77   # CLOSED-V2 (S0A", "# CLOSED-V2 (S0A");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-hold") && p.contains("no closed_v2 call between the queue lock"));
    }

    @Test
    void theQueueOffSite_withItsCheckDeleted_isFound() throws Exception {
        edit("bb-build", "( LIB_READONLY=1; . \"$(dirname \"$SELF\")/bb-queue-lib.sh\"; ! closed_v2 ) || exit 77", ":");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-build") && p.contains("DIRECT") && p.contains("no closed_v2 call in its block"));
    }

    // ---- the check in the wrong place -----------------------------------------------------------------------------------------
    @Test
    void theBbHoldCheck_afterTheTicketWrite_isFound() throws Exception {
        edit("bb-hold", "closed_v2 && finish 77   # CLOSED-V2", "# CLOSED-V2");
        edit("bb-hold", "} > \"$T\"\n", "} > \"$T\"\nclosed_v2 && finish 77\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-hold") && p.contains("no closed_v2 call between the queue lock"));
    }

    @Test
    void theBbBuildCheck_outsideTheQueueLock_isFound() throws Exception {
        edit("bb-build", "exec 8> \"$Q/.lock\"; flock 8\nclosed_v2 && exit 77", "closed_v2 && exit 77\nexec 8> \"$Q/.lock\"; flock 8");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-build") && p.contains("no closed_v2 call between the queue lock"));
    }

    @Test
    void theQueueOffCheck_afterTheLaunch_isFound() throws Exception {
        edit("bb-build", "  ( LIB_READONLY=1; . \"$(dirname \"$SELF\")/bb-queue-lib.sh\"; ! closed_v2 ) || exit 77", "  :");
        edit("bb-build", "  exec \"$(dirname \"$SELF\")/bb-build-direct\" \"$@\"\n", "  exec \"$(dirname \"$SELF\")/bb-build-direct\" \"$@\"\n  closed_v2 && exit 77\n");

        assertThat(found()).anyMatch(p -> p.contains("DIRECT") && p.contains("no closed_v2 call in its block"));
    }

    // ---- entrances that write no ticket ----------------------------------------------------------------------------------------
    @Test
    void aNewLaunchOfBbBuildDirect_inAnotherTool_isFound() throws Exception {
        append("bb-await", "\nexec \"$HOME/tools/bb-build-direct\" \"$@\"\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-await") && p.contains("DIRECT"));
    }

    // ---- C-J2: a tested path is a read; each occurrence is judged alone ---------------------------------------------------------
    @Test
    void aPresenceTestOfBbBuildDirect_isARead_notAFinding() throws Exception {
        append("bb-await", "\n[ ! -e \"$T/bb-build-direct\" ] || echo present\n");

        assertThat(found()).isEmpty();
    }

    @Test
    void everyTestOperatorForm_isARead_notAFinding() throws Exception {
        append("bb-await",
               "\n[[ -f \"$T/bb-build-direct\" ]] && echo f\ntest -x \"$T/bb-build-direct\" && echo x\n[ -r \"$T/bb-build-direct\" ] || echo r\n");

        assertThat(found()).isEmpty();
    }

    @Test
    void aLaunchOfBbBuildDirectWithArguments_isFound() throws Exception {
        append("bb-await", "\n\"$T/bb-build-direct\" args\n");

        assertThat(found()).anyMatch(p -> p.contains("ops/bb/bb-await") && p.contains("DIRECT") && p.contains("no closed_v2 call in its block"));
    }

    @Test
    void aTestAndALaunchOnOneLine_isExactlyOneFinding() throws Exception {
        append("bb-await", "\n[ -x \"$T/bb-build-direct\" ] && \"$T/bb-build-direct\"\n");

        var direct = ClosedV2Scan.sites(copy).stream().filter(x -> x.kind() == ClosedV2Scan.Kind.DIRECT && x.file().equals("ops/bb/bb-await")).toList();

        assertThat(direct).as("the test is a read, the launch is a site").hasSize(1);
        assertThat(found().stream().filter(p -> p.contains("ops/bb/bb-await") && p.contains("no closed_v2 call in its block"))).hasSize(1);
    }

    @Test
    void aTestThenAndAndALaunchWithAnOption_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -n \"$v\" && bash -x \"$T/bb-build-direct\"\n");

        assertOneDirectFinding();
    }

    @Test
    void aTestThenSemicolonAndALaunchWithAnOption_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -f x; sh -e \"$T/bb-build-direct\" args\n");

        assertOneDirectFinding();
    }

    @Test
    void aLaunchInsideACommandSubstitutionOfATest_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -n \"$(sh -x \"$T/bb-build-direct\")\"\n");

        assertOneDirectFinding();
    }

    @Test
    void aLaunchInsideBackticksAfterATest_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -n \"$v\" `sh -x \"$T/bb-build-direct\"`\n");

        assertOneDirectFinding();
    }

    @Test
    void aLaunchAfterAClosingParenthesisOfATest_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -n \"$(cat y)\" ) sh -x \"$T/bb-build-direct\"\n");

        assertOneDirectFinding();
    }

    @Test
    void aTestWithAnAndedFileOperator_isARead_notAFinding() throws Exception {
        append("bb-await", "\ntest -n \"$v\" -a -e \"$T/bb-build-direct\"\n");

        assertThat(found()).isEmpty();
    }

    // S1 (verifier of 783c71014): the operand of a test ends at the first command separator, substitution or backtick, spaced or not
    @Test
    void s1_aTestThenAnUnspacedAndAndALaunch_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -x \"$T/bb-build-direct\"&&\"$T/bb-build-direct\"\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aTestThenAnUnspacedOrOrAndALaunch_isExactlyOneFinding() throws Exception {
        append("bb-await", "\n[ -e x ]||\"$T/bb-build-direct\"\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aTestThenAnUnspacedSemicolonAndALaunchWithArguments_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -f x;\"$T/bb-build-direct\" args\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aTestThenAnUnspacedPipeAndALaunch_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -f x|\"$T/bb-build-direct\"\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aLaunchInsideAnUnspacedCommandSubstitutionOfATest_isExactlyOneFinding() throws Exception {
        append("bb-await", "\n[ -e \"$(\"$T/bb-build-direct\" --print)\" ]\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aLaunchInsideUnspacedBackticksOfATest_isExactlyOneFinding() throws Exception {
        append("bb-await", "\n[ -s \"`$T/bb-build-direct`\" ]\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aBracketTestClosedThenAnUnspacedSemicolonAndALaunch_isExactlyOneFinding() throws Exception {
        append("bb-await", "\n[ -e x ];\"$T/bb-build-direct\"\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aLaunchAfterARedirectionOfATest_isExactlyOneFinding() throws Exception {
        append("bb-await", "\ntest -e x>\"$T/bb-build-direct\"\n");

        assertOneDirectFinding();
    }

    @Test
    void s1_aTestOfAQuotedBracedPath_isStillARead_notAFinding() throws Exception {
        append("bb-await", "\n[[ -e \"${T}/bb-build-direct\" ]] && echo present\n");

        assertThat(found()).isEmpty();
    }

    private void assertOneDirectFinding() throws IOException {
        var direct = ClosedV2Scan.sites(copy).stream().filter(x -> x.kind() == ClosedV2Scan.Kind.DIRECT && x.file().equals("ops/bb/bb-await")).toList();

        assertThat(direct).hasSize(1);
        assertThat(found().stream().filter(p -> p.contains("ops/bb/bb-await") && p.contains("no closed_v2 call in its block"))).hasSize(1);
    }

    @Test
    void theNameThroughAVariable_isNotSeen_todaysLimit() throws Exception {
        append("bb-await", "\nN=bb-build-direct\n\"$T/$N\" args\n");

        assertThat(found()).noneMatch(p -> p.contains("ops/bb/bb-await"));
    }

    @Test
    void aNewMavenLaunch_inAnotherOpsBbTool_isFound() throws Exception {
        append("bb-await", "\n\"$MVN\" -B install\n");

        assertThat(found()).anyMatch(p -> p.contains("MAVEN|ops/bb/bb-await"));
    }

    @Test
    void aNewMavenLaunch_inANewOpsBbTool_isFound() throws Exception {
        Files.writeString(tool("bb-extra"), "#!/bin/sh\nmvn -B verify\n");

        assertThat(found()).anyMatch(p -> p.contains("MAVEN|ops/bb/bb-extra"));
    }

    @Test
    void aJavaMainSource_namingBbBuildDirect_isFound() throws Exception {
        var java = Files.createDirectories(copy.resolve("temper-x/src/main/java"));

        Files.writeString(java.resolve("Launch.java"), "class Launch { String tool = \"tools/bb-build-direct\"; }\n");

        assertThat(found()).anyMatch(p -> p.contains("Launch.java") && p.contains("bb-build-direct"));
    }

    @Test
    void aJavaMainSource_writingAQueueTicket_isFound() throws Exception {
        var java = Files.createDirectories(copy.resolve("temper-x/src/main/java"));

        Files.writeString(java.resolve("Enqueue.java"),
                          "class Enqueue { void go(java.nio.file.Path q) throws Exception { java.nio.file.Files.writeString(q.resolve(\"waiting/x\"), \"id=x\"); } }\n");

        assertThat(found()).anyMatch(p -> p.contains("Enqueue.java"));
    }

    // ---- precision: what is not an entrance ------------------------------------------------------------------------------------
    @Test
    void aCommentAndAReadOfWaiting_areNotFindings() throws Exception {
        append("bb-await", "\n# printf 'id=x' > \"$Q/waiting/$X\"\n[ -f \"$Q/waiting/$X\" ] && cat \"$Q/waiting/$X\" > /dev/null\nls \"$Q/running\" 2>&1 > \"$HOME/out.txt\"\n");

        assertThat(found()).isEmpty();
    }
}
