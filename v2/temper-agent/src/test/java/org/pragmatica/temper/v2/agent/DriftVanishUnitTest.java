package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.assertj.core.api.Assertions.assertThat;

/// A cgroup that vanishes mid-walk is quiet everywhere in the drift read (C-S2-WP6-GAPS: a missing `memory.oom.group` proven by
/// ENOENT stays quiet; the same proof, at any other read of a cgroup the walk listed a moment ago, is the same answer). The kernel
/// refuses to remove a cgroup that has children or processes, so ENOENT on a listed cgroup is proof that it holds nothing now.
/// Only ENOENT is quiet: a listing that fails any other way still fails the read.
class DriftVanishUnitTest {
    private static final String SSHD = "system.slice/sshd.service";
    private static final String GONE = "gone.scope";

    /// The real tree, except that listing the cgroup answers as `answer` does.
    private static HostTree answering(HostTree real, String cgroup, Result<List<String>> answer) {
        var path = HostPath.CGROUP_DIR.in(cgroup).unwrap();

        return listed -> listed.equals(path)
                         ? answer
                         : real.children(listed);
    }

    /// The real tree, except that the root lists one more child, which has no files (or the few the test gives it).
    private static HostTree withGhostRootChild(HostTree real) {
        var root = HostPath.CGROUP_ROOT.path();

        return listed -> listed.equals(root)
                         ? real.children(listed).map(DriftVanishUnitTest::plusGhost)
                         : real.children(listed);
    }

    private static List<String> plusGhost(List<String> names) {
        var all = new ArrayList<>(names);

        all.add(GONE);
        return all;
    }

    @Test
    void aCgroupListedAndGoneBeforeItsOwnListingIsQuiet(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);
        var tree = answering(fixture.tree(), SSHD, Absent.absent(HostPath.CGROUP_DIR.in(SSHD).unwrap()).result());
        var reading = fixture.readThrough(tree).unwrap();

        assertThat(reading.differences()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void aRootChildListedAndGoneBeforeItsEventsAreReadIsQuiet(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);
        var reading = fixture.readThrough(withGhostRootChild(fixture.tree())).unwrap();

        assertThat(reading.differences()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void aRootChildGoneBetweenItsEventsAndItsMemoryReadIsQuiet(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.CGROUP_EVENTS.in(GONE).unwrap(), "populated 0\nfrozen 0\n");
        var reading = fixture.readThrough(withGhostRootChild(fixture.tree())).unwrap();

        assertThat(reading.differences()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void aListingThatFailsAnyOtherWayStillFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);
        var tree = answering(fixture.tree(), SSHD, Unreadable.unreadable(HostPath.CGROUP_DIR.in(SSHD).unwrap(), "access denied").result());

        assertThat(fixture.readThrough(tree).isFailure()).isTrue();
    }

    @Test
    void aVanishDoesNotHideDriftElsewhere(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir).oomGroup("system.slice", 1);
        var tree = answering(fixture.tree(), SSHD, Absent.absent(HostPath.CGROUP_DIR.in(SSHD).unwrap()).result());
        var reading = fixture.readThrough(tree).unwrap();

        assertThat(reading.headroomZero()).isTrue();
        assertThat(reading.differences()).anyMatch(text -> text.contains("system.slice memory.oom.group"));
    }
}
