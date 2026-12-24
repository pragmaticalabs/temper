package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostMirrors;
import org.pragmatica.temper.v2.agent.adapter.MirrorCare;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;

/// #565: every poll names the repositories this host holds a mirror of, so the controller offers it a job of no other and refuses a submit no host can take.
class HostPollSourceNamesItsMirrorsTest {
    private static final String ROOT = "/mirror";

    private static HostDirectory holding(Map<String, List<String>> held) {
        return path -> Option.option(held.get(path)).toResult(HostError.Absent.absent(path));
    }

    private static HostDirectory unreadableAt(String broken, Map<String, List<String>> held) {
        return path -> path.equals(broken)
                       ? HostError.Unreadable.unreadable(path, "Permission denied").result()
                       : holding(held).subdirectories(path);
    }

    private static PollBody polled(Path root, HostDirectory directories, List<Alarm> raised) {
        return WiredFixture.source(WiredFixture.quiet(root), HostMirrors.hostMirrors(directories, ROOT, MirrorCare.untouched()), raised)
                           .snapshot(9)
                           .unwrap();
    }

    private static Option<List<String>> named(Path root, HostDirectory directories) {
        return polled(root, directories, new ArrayList<>()).mirrors();
    }

    @Test
    void thePoll_namesEveryMirror_ownerAndName_sorted(@TempDir Path root) {
        var held = holding(Map.of(ROOT, List.of("siy", "pragmaticalabs"), ROOT + "/pragmaticalabs", List.of("temper.git", "pragmatica.git"), ROOT + "/siy", List.of("Other.repo_1.git")));

        assertThat(named(root, held)).isEqualTo(Option.some(List.of("pragmaticalabs/pragmatica", "pragmaticalabs/temper", "siy/Other.repo_1")));
    }

    @Test
    void aHostWithoutAMirrorDirectory_namesNone_andKeepsItsCapacity(@TempDir Path root) {
        var raised = new ArrayList<Alarm>();
        var body = polled(root, holding(Map.of()), raised);

        assertThat(body.mirrors()).isEqualTo(Option.some(List.of()));
        assertThat(body.h()).isPositive();
        assertThat(raised).isEmpty();
    }

    @Test
    void anOwnerDirectoryThatWentAway_holdsNone(@TempDir Path root) {
        assertThat(named(root, holding(Map.of(ROOT, List.of("gone", "acme"), ROOT + "/acme", List.of("app.git"))))).isEqualTo(Option.some(List.of("acme/app")));
    }

    @Test
    void whatIsNoMirror_isNotNamed_andNeverMakesThePollUnreadable(@TempDir Path root) {
        var held = holding(Map.of(ROOT, List.of("acme"), ROOT + "/acme", List.of("app.git", "app.git.old", "notes", ".git", "a b.git")));

        assertThat(named(root, held)).isEqualTo(Option.some(List.of("acme/app")));
    }

    @Test
    void moreMirrorsThanAPollMayName_areCutToTheLimit(@TempDir Path root) {
        var many = IntStream.range(0, PollBody.MAX_MIRRORS + 1).mapToObj(at -> "app-" + (100 + at) + ".git").toList();
        var names = named(root, holding(Map.of(ROOT, List.of("acme"), ROOT + "/acme", many))).unwrap();

        assertThat(names).hasSize(PollBody.MAX_MIRRORS).startsWith("acme/app-100").doesNotContain("acme/app-164");
    }

    /// An empty list would make the controller refuse every submit for the repository; no list leaves it as an agent that does not say, and `h = 0` keeps jobs away.
    @Test
    void aMirrorDirectoryThatCannotBeRead_namesNothing_andOffersNoCapacity(@TempDir Path root) {
        var held = Map.of(ROOT, List.of("acme"), ROOT + "/acme", List.of("app.git"));

        for (var broken : List.of(ROOT, ROOT + "/acme")) {
            var raised = new ArrayList<Alarm>();
            var body = polled(root, unreadableAt(broken, held), raised);

            assertThat(body.mirrors()).as(broken).isEqualTo(Option.none());
            assertThat(body.h()).as(broken).isZero();
            assertThat(body.free()).as(broken).isZero();
            assertThat(body.localAlarms()).as(broken).anyMatch(text -> text.contains("headroom-unknown"));
        }
    }

    /// The production wiring (`AgentMain`) reads the directory the jobs are prepared from.
    @Test
    void theAgentAsItIsWired_namesTheMirrorsOfItsOwnStateDirectory(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        Files.createDirectories(wiring.state().resolve("mirror/pragmaticalabs/temper.git"));

        assertThat(wiring.productionSource().mirrors().usable()).isEqualTo(Result.success(List.of("pragmaticalabs/temper")));
    }
}
