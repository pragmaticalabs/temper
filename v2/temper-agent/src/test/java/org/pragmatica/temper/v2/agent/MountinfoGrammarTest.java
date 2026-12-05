package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.assertj.core.api.Assertions.assertThat;

/// LEVEL B: `/proc/self/mountinfo` is read by the one grammar parser. The table holds, under each filesystem type, the super-options of
/// every mount of that type (the last column: where `memory_localevents` shows); any line that does not fit makes the whole file
/// unreadable.
class MountinfoGrammarTest {
    private static final String CGROUP2 = "30 25 0:27 / /sys/fs/cgroup rw,nosuid shared:9 - cgroup2 cgroup2 ";

    private static List<String> options(String text, String type) {
        return HostText.table(Grammar.MOUNTINFO, text).unwrap().names(type).unwrap();
    }

    private static boolean unreadable(String text) {
        return HostText.table(Grammar.MOUNTINFO, text).isFailure();
    }

    @Test
    void theEntryIsInTheTableOfHostPaths() {
        assertThat(HostPath.PROC_SELF_MOUNTINFO.path()).isEqualTo("/proc/self/mountinfo");
        assertThat(HostPath.PROC_SELF_MOUNTINFO.grammar()).isEqualTo(Grammar.MOUNTINFO);
    }

    @Test
    void theSuperOptionsOfACgroup2MountAreHeldUnderItsType() {
        assertThat(options(MountFixture.CLEAN, "cgroup2")).containsExactly("rw", "nsdelegate", "memory_recursiveprot");
        assertThat(options(MountFixture.CLEAN, "ext4")).containsExactly("rw", "errors=remount-ro");
    }

    @Test
    void theMountOptionsColumnIsNotTheSuperOptions() {
        assertThat(options(MountFixture.CLEAN, "cgroup2")).doesNotContain("nosuid", "relatime");
    }

    @Test
    void everyMountOfOneTypeContributes() {
        var text = CGROUP2 + "rw,nsdelegate\n" + "31 25 0:28 / /other rw - cgroup2 cgroup2 rw,memory_localevents\n";

        assertThat(options(text, "cgroup2")).containsExactly("rw", "nsdelegate", "rw", "memory_localevents");
    }

    @Test
    void anyNumberOfOptionalFieldsIsRead() {
        assertThat(options("30 25 0:27 / /a rw - cgroup2 cgroup2 rw\n", "cgroup2")).containsExactly("rw");
        assertThat(options("30 25 0:27 / /a rw shared:1 master:2 propagate_from:3 - cgroup2 cgroup2 rw\n", "cgroup2")).containsExactly("rw");
    }

    @Test
    void aTypeWithNoMountIsNotInTheTable() {
        assertThat(HostText.table(Grammar.MOUNTINFO, MountFixture.CLEAN).unwrap().names("cgroup2").isSuccess()).isTrue();
        assertThat(HostText.table(Grammar.MOUNTINFO, MountFixture.CLEAN).unwrap().names("tmpfs").isFailure()).isTrue();
    }

    @Test
    void aTextThatEndsInsideALine_isUnreadable() {
        assertThat(unreadable(CGROUP2 + "rw")).isTrue();
    }

    @Test
    void aTextWithNoMount_isUnreadable() {
        assertThat(unreadable("")).isTrue();
        assertThat(unreadable("\n")).isTrue();
    }

    @Test
    void aLineThatDoesNotFit_makesTheWholeFileUnreadable() {
        assertThat(unreadable(MountFixture.CLEAN + "garbage\n")).as("too few columns").isTrue();
        assertThat(unreadable("x 25 0:27 / /a rw - cgroup2 cgroup2 rw\n")).as("id not a number").isTrue();
        assertThat(unreadable("30 y 0:27 / /a rw - cgroup2 cgroup2 rw\n")).as("parent not a number").isTrue();
        assertThat(unreadable("30 25 027 / /a rw - cgroup2 cgroup2 rw\n")).as("device not major:minor").isTrue();
        assertThat(unreadable("30 25 0:27 / /a rw shared:1 cgroup2 cgroup2 rw\n")).as("no separator").isTrue();
        assertThat(unreadable("30 25 0:27 / /a rw - cgroup2 cgroup2\n")).as("no super-options").isTrue();
        assertThat(unreadable("30 25 0:27 / /a rw - cgroup2 cgroup2 rw extra\n")).as("a column after the super-options").isTrue();
    }

    @Test
    void aBlankLineBetweenMounts_isUnreadable() {
        assertThat(unreadable("30 25 0:27 / /a rw - cgroup2 cgroup2 rw\n\n30 25 0:27 / /a rw - cgroup2 cgroup2 rw\n")).isTrue();
    }
}
