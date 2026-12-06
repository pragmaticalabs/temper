package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.JobSources;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.source.SourceError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// The production source step (`JobSources`): an id the book holds was prepared when its `accept.json` was written, so nothing is fetched or run for it
/// again (an offer repeats until the controller reads the accept); an id it does not hold is prepared in the workspace `<workspaces>/<id>` of the mirror of
/// its repo, after whatever an earlier preparation left there is cleared (a stop between the add and the accept must not make the retry fail at the add).
class JobSourcesTest {
    private static final String ID = "t00000000001";

    private final List<String> fetched = new ArrayList<>();
    private final List<String> ran = new ArrayList<>();

    private Result<byte[]> fetch(String sha256) {
        fetched.add(sha256);

        return Result.success(new byte[]{1, 2, 3});
    }

    private Result<CommandOutput> git(List<String> argv) {
        ran.add(String.join(" ", argv));

        return Result.success(CommandOutput.commandOutput(1, "refused"));
    }

    @Test
    void anIdTheBookHolds_isNotFetchedOrRunAgain(@TempDir Path dir) {
        var held = BookStores.jsonStore(FakeTickets.empty().accepted(ID, 7, BookFixture.GIB));
        var sources = JobSources.jobSources(held, this::fetch, this::git, dir.resolve("mirror"), dir.resolve("ws"));
        var prepared = sources.prepared(BookFixture.offer(ID, BookFixture.GIB));

        assertThat(prepared.isSuccess()).as("the preparation").isTrue();
        assertThat(fetched).as("the bundles fetched").isEmpty();
        assertThat(ran).as("the git calls").isEmpty();
    }

    @Test
    void anIdTheBookDoesNotHold_isClearedFirst_thenFetchedByTheOffersSourceAndRefusedByTheSourcesCause(@TempDir Path dir) {
        var empty = BookStores.jsonStore(FakeTickets.empty());
        var sources = JobSources.jobSources(empty, this::fetch, this::git, dir.resolve("mirror"), dir.resolve("ws"));
        var prepared = sources.prepared(BookFixture.offer(ID, BookFixture.GIB));

        assertThat(prepared.isFailure()).as("the preparation of bytes that do not hash to the name").isTrue();
        prepared.onFailure(cause -> assertThat(cause).as("the cause")
                                              .isInstanceOf(SourceError.HashMismatch.class));
        assertThat(fetched).as("the bundles fetched").containsExactly("source-sha256");
        assertThat(ran).as("the git calls: the clearing, and nothing after the refusal").hasSize(2);
        assertThat(ran.getFirst()).as("the first call")
                  .contains("worktree remove --force " + dir.resolve("ws").resolve(ID).toAbsolutePath());
        assertThat(ran.getLast()).as("the second call").contains("worktree prune");
        assertThat(ran.getFirst()).as("the mirror of the repo")
                  .contains(dir.resolve("mirror").resolve("pragmaticalabs/temper.git").toString());
    }
}
