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
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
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
        var body = polled(root, held, new ArrayList<>());

        assertThat(body.mirrors()).isEqualTo(Option.some(List.of("acme/app")));
        assertThat(body.h()).as("a stray directory costs no capacity").isPositive();
        assertThat(body.localAlarms()).containsExactly("mirrors left out of the poll, no <owner>/<name>.git: 4: acme/.git, acme/a b.git, acme/app.git.old, acme/notes");
    }

    /// The controller reads the poll the agent wrote: a name it refuses would refuse the whole poll, and the host would fall silent.
    @Test
    void aPollFromAHostWithAStrayDirectory_isOneTheControllerReads(@TempDir Path root) {
        var body = polled(root, holding(Map.of(ROOT, List.of("ac me", "acme"), ROOT + "/ac me", List.of("app.git"), ROOT + "/acme", List.of("a b.git", "app.git"))), new ArrayList<>());

        var read = ProtocolJson.mapper().writeAsString(body).flatMap(json -> ProtocolJson.mapper().readString(json, PollBody.class)).unwrap();

        assertThat(read.mirrors()).isEqualTo(Option.some(List.of("acme/app")));
    }

    @Test
    void aStrayDirectoryThatIsGone_isNoLongerSaid(@TempDir Path root) {
        var acme = new ArrayList<>(List.of("app.git", "notes"));
        var source = WiredFixture.source(WiredFixture.quiet(root), HostMirrors.hostMirrors(holding(Map.of(ROOT, List.of("acme"), ROOT + "/acme", acme)), ROOT, MirrorCare.untouched()), new ArrayList<>());

        assertThat(source.snapshot(9).unwrap().localAlarms()).hasSize(1);
        assertThat(source.snapshot(9).unwrap().localAlarms()).as("still there, still said").hasSize(1);

        acme.remove("notes");

        assertThat(source.snapshot(9).unwrap().localAlarms()).isEmpty();
    }

    /// The controller refuses a poll with an alarm of more than 200 characters or with a line break in its journal line.
    @Test
    void manyStrayDirectories_areOneLineOfTheWidthTheControllerTakes_theCountFirst(@TempDir Path root) {
        var stray = IntStream.range(0, 40).mapToObj(at -> "stray\n" + at).toList();
        var alarms = polled(root, holding(Map.of(ROOT, List.of("acme"), ROOT + "/acme", stray)), new ArrayList<>()).localAlarms();

        assertThat(alarms).singleElement().satisfies(text -> assertThat(text).startsWith("mirrors left out of the poll, no <owner>/<name>.git: 40: acme/stray 0, ").hasSize(200).doesNotContain("\n"));
    }

    @Test
    void moreMirrorsThanAPollMayName_areCutToTheLimit(@TempDir Path root) {
        var many = IntStream.range(0, PollBody.MAX_MIRRORS + 1).mapToObj(at -> "app-" + (100 + at) + ".git").toList();
        var body = polled(root, holding(Map.of(ROOT, List.of("acme"), ROOT + "/acme", many)), new ArrayList<>());

        assertThat(body.mirrors().unwrap()).hasSize(PollBody.MAX_MIRRORS).startsWith("acme/app-100").doesNotContain("acme/app-164");
        assertThat(body.localAlarms()).containsExactly("mirrors left out of the poll, more than 64: 1: acme/app-164");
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

        assertThat(wiring.productionSource().mirrors().listing().map(HostMirrors.Listing::names)).isEqualTo(Result.success(List.of("pragmaticalabs/temper")));
    }
}
