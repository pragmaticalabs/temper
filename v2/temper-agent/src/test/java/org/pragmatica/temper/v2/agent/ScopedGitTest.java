package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.GitCommand;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.adapter.ScopedGit;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.Environment;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#567: the vector and the environment of a scoped git call, and what each way of ending it is read as. No scope is made here: the inner runner is scripted.
class ScopedGitTest {
    private static final String ENTERED = "temper-git-entered\n";
    private static final long LIMIT = 512L * 1024 * 1024;
    private static final List<String> GIT = GitCommand.gitCommand(Path.of("/srv/mirror"), "bundle", "verify", "/tmp/b");

    private final List<String> argv = new ArrayList<>();
    private final List<Environment> environments = new ArrayList<>();

    @Test
    void everyCallIsAScopeOfItsOwnInTheGitSlice_withTheLimit_andEndsWithTheAgent() {
        answering(0, ENTERED).run(GIT, GitCommand.ENVIRONMENT);

        var scope = argv.subList(0, argv.indexOf("--"));

        assertThat(scope).startsWith("systemd-run", "--user", "--scope", "--quiet", "--collect", "--slice=temper-git.slice")
                         .containsSequence("-p", "MemoryMax=536870912")
                         .containsSequence("-p", "MemorySwapMax=0")
                         .containsSequence("-p", "OOMPolicy=kill")
                         .containsSequence("-p", "BindsTo=temper-agent.service")
                         .containsSequence("-p", "After=temper-agent.service");
        assertThat(argv.subList(argv.size() - GIT.size(), argv.size())).isEqualTo(GIT);
    }

    /// temper#589: git starts its own cleanup of the mirror from a fetch, in the fetch's scope; it peaked at 414 MiB and was killed at 519.
    @Test
    void aFetchMayUseTwiceTheLimit_forTheCleanupItStarts_andItsCauseNamesThatLimit() {
        var fetch = GitCommand.gitCommand(Path.of("/srv/mirror"), "fetch", "--quiet", "origin");
        var answer = answering(137, ENTERED).run(fetch, GitCommand.ENVIRONMENT);

        assertThat(argv).containsSequence("-p", "MemoryMax=1073741824").doesNotContain("MemoryMax=536870912");
        assertThat(answer.fold(Cause::message, CommandOutput::output)).isEqualTo("git fetch ran out of its memory limit of 1024 MiB");
    }

    /// A first clone reads a whole repository where a fetch reads what is new.
    @Test
    void aCloneMayUseTwiceTheLimitToo() {
        answering(0, ENTERED).run(GitCommand.gitCommand(Path.of("/srv/clone"), "clone", "--quiet", "--mirror", "--", "https://github.com/acme/tool.git", "made.git"),
                                  GitCommand.ENVIRONMENT);

        assertThat(argv).containsSequence("-p", "MemoryMax=1073741824");
    }

    @Test
    void theOnlyAddedVariableIsTheUserManagersDirectory_andItIsUnsetBeforeGit() {
        answering(0, ENTERED).run(GIT, GitCommand.ENVIRONMENT);

        var environment = environments.getFirst();

        assertThat(environment.exact()).isTrue();
        assertThat(environment.variables()).containsAllEntriesOf(GitCommand.ENVIRONMENT.variables())
                                           .containsEntry("XDG_RUNTIME_DIR", "/run/user/1234")
                                           .hasSize(GitCommand.ENVIRONMENT.variables().size() + 1);
        assertThat(argv).anyMatch(part -> part.contains("unset XDG_RUNTIME_DIR INVOCATION_ID; exec \"$@\""));
    }

    @Test
    void gitsOwnAnswerIsWhatFollowsTheMarker() {
        var answer = answering(1, "Running as unit: x.scope\n" + ENTERED + "fatal: bad object\n").run(GIT, GitCommand.ENVIRONMENT);

        assertThat(answer).isEqualTo(Result.success(CommandOutput.commandOutput(1, "fatal: bad object\n")));
    }

    @Test
    void anAnswerWithoutTheMarkerNeverCameFromGit() {
        assertThat(failure(1, "Failed to connect to bus: No such file or directory\n")).contains("was not started in its scope")
                                                                                      .contains("Failed to connect to bus");
    }

    @Test
    void exit137IsTheMemoryLimit_anyOtherSignalIsNamed() {
        assertThat(failure(137, ENTERED)).isEqualTo("git bundle ran out of its memory limit of 512 MiB");
        assertThat(failure(139, ENTERED)).isEqualTo("git bundle was killed by signal 11");
    }

    @Test
    void aProgramThatCouldNotBeExecutedIsNoAnswer() {
        assertThat(failure(127, ENTERED + "sh: exec: git: not found\n")).contains("could not be executed");
    }

    @Test
    void theProductionSeamsPutGitIntoTheScope_theSeamsOfATestKeepTheirRunner() {
        assertThat(AgentSeams.production().gitRunner(LIMIT, "1234")).isInstanceOf(ScopedGit.class);
        assertThat(AgentSeams.production().cloneRunner(LIMIT, "1234")).isInstanceOf(ScopedGit.class);

        var plain = answering(0, ENTERED).runner();
        var seams = AgentSeams.agentSeams(plain, plain, stop -> stop, alarm -> {}, Option.none(), Duration.ofSeconds(1), Option.none(), HostClock.system());

        assertThat(seams.gitRunner(LIMIT, "1234")).isSameAs(plain);
        assertThat(seams.cloneRunner(LIMIT, "1234")).isSameAs(plain);
    }

    private String failure(int exit, String output) {
        var answer = answering(exit, output).run(GIT, GitCommand.ENVIRONMENT);

        assertThat(answer.isFailure()).as("never an answer of git: " + answer).isTrue();

        return answer.fold(Cause::message, CommandOutput::output);
    }

    private ScopedGit answering(int exit, String output) {
        SeenEnvironment inner = (given, environment) -> {
            argv.clear();
            argv.addAll(given);
            environments.add(environment);

            return Result.success(CommandOutput.commandOutput(exit, output));
        };

        return ScopedGit.scopedGit(inner, LIMIT, "1234");
    }
}
