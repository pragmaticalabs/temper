package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.Env;
import org.pragmatica.temper.v2.cli.FixtureRepo;
import org.pragmatica.temper.v2.cli.SubmitBody;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper script` (#550) with real git and the real client against a fake controller: the file named after `--` must be a regular file of the
/// submitted commit, and what is not one is refused by name (exit 30) before the controller gets any request.
class ScriptVerbTest {
    private static final String BLOB = "b".repeat(64);

    @TempDir
    Path directory;

    private Path work;
    private String head;
    private FakeController controller;

    @BeforeEach
    void repositoryAndController() throws Exception {
        work = Files.createDirectories(directory.resolve("work"));
        Files.writeString(work.resolve(".gitignore"), "ignored.sh\n");

        var base = FixtureRepo.commitAll(work, "base");

        FixtureRepo.git(work, "remote", "add", "origin", "https://github.com/o/r.git");
        FixtureRepo.git(work, "update-ref", "refs/remotes/origin/main", base);
        Files.createDirectories(work.resolve("ops"));
        Files.writeString(work.resolve("ops/check.sh"), "exit 0\n");
        Files.writeString(work.resolve("ignored.sh"), "exit 0\n");
        Files.createSymbolicLink(work.resolve("link.sh"), Path.of("ops/check.sh"));
        Files.createSymbolicLink(work.resolve("linked"), Path.of("ops"));
        Files.createDirectories(work.resolve("module"));
        FixtureRepo.commitAll(work, "scripts");
        FixtureRepo.git(work, "update-index", "--add", "--cacheinfo", "160000," + base + ",module");
        head = FixtureRepo.commitAll(work, "submodule");
        controller = FakeController.serving("/api/v1/sources", _ -> FakeController.Reply.ok(BLOB))
                                   .also("/api/v1/tickets", _ -> FakeController.Reply.ok("{\"id\":\"t-9\",\"dedup\":false,\"text\":\"ticket t-9\"}"));
    }

    @AfterEach
    void stop() {
        controller.close();
    }

    @Test
    void aCommittedFile_isSubmittedAsAScriptOfTheHead_withItsArgumentsUnchanged() {
        var answer = script(List.of("--mem", "4", "--deadline", "20", "--host", "cloudbb-11"),
                            "ops/check.sh", "-pl", "core", "test", "--tests", "", "a b", "$HOME");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).isEqualTo("ticket t-9\n");
        assertThat(controller.requests()).extracting(request -> request.substring(0, request.indexOf('|')))
                                         .containsExactly("/api/v1/sources", "/api/v1/tickets");

        var body = ProtocolJson.mapper().readString(controller.bodies().getLast(), SubmitBody.class).unwrap();

        assertThat(body.lane()).isEqualTo("lane-a");
        assertThat(body.source()).isEqualTo(BLOB);
        assertThat(body.pin()).isEqualTo(Option.some("cloudbb-11"));
        assertThat(body.spec().kind()).isEqualTo("script");
        assertThat(body.spec().sha()).isEqualTo(head);
        assertThat(body.spec().args()).containsExactly("ops/check.sh", "-pl", "core", "test", "--tests", "", "a b", "$HOME");
        assertThat(body.spec().tests()).isEmpty();
        assertThat(body.spec().its()).isEmpty();
        assertThat(body.spec().memGiB()).isEqualTo(Option.some(4));
        assertThat(body.spec().repeat()).isEqualTo(1);
        assertThat(body.spec().runDeadlineSeconds()).isEqualTo(Option.some(1200));
        assertThat(body.spec().bootstrap()).isEqualTo(Option.none());
    }

    /// The invariant: nothing is uploaded for a path that is not a regular file at the head.
    @Test
    void aSymlink_isRefusedByName_andTheControllerGetsNoRequest() {
        assertRefused(sized("link.sh"), "script-symlink", "link.sh", head);
    }

    @Test
    void aDirectory_isRefusedByName_andTheControllerGetsNoRequest() {
        assertRefused(sized("ops"), "script-directory", "ops", head);
    }

    @Test
    void aSubmodule_isRefusedByName_andTheControllerGetsNoRequest() {
        assertRefused(sized("module"), "script-submodule", "module", head);
    }

    @Test
    void anAbsentPath_isRefusedByName_andTheControllerGetsNoRequest() {
        assertRefused(sized("ops/none.sh"), "script-absent", "ops/none.sh", head);
    }

    /// The commit is asked, not the disk: an ignored file passes the clean-tree check and is not in the bundle.
    @Test
    void aFileOnlyOnDisk_isAbsent() {
        assertRefused(sized("ignored.sh"), "script-absent", "ignored.sh");
    }

    @Test
    void aFileReachedThroughASymlinkedDirectory_isAbsent() {
        assertRefused(sized("linked/check.sh"), "script-absent", "linked/check.sh");
    }

    /// git would read a wildcard as a pattern; here it is a name no entry has.
    @Test
    void aWildcard_isAName_notAPattern() {
        assertRefused(sized("ops/*.sh"), "script-absent", "ops/*.sh");
    }

    @Test
    void aPathNotWrittenFromTheRoot_isRefusedNamingIt() {
        for (var path : List.of("./ops/check.sh", "/ops/check.sh", "../work/ops/check.sh", "ops//check.sh", "-x", "ops/")) {
            assertRefused(sized(path), "script path '" + path + "'");
        }
    }

    @Test
    void noFileAfterTheDoubleDash_isRefusedSayingWhatIsMissing() {
        assertRefused(sized(), "script needs the path of its file after --");
        assertRefused(Cli.run(List.of("script", "--src", work.toString(), "--repo", "o/r", "--lane", "lane-a", "--mem", "4", "--deadline", "20", "ops/check.sh"),
                              Result.success(env())),
                      "script needs the path of its file after --");
    }

    @Test
    void theFlagsOfOtherKinds_areRefusedByName() {
        for (var flag : List.of("--tests", "--its", "--bootstrap", "--full-reason", "--spec")) {
            assertRefused(script(List.of("--mem", "4", "--deadline", "20", flag, "X"), "ops/check.sh"), "unknown flag " + flag);
        }
    }

    @Test
    void aRepeatAboveOne_isRefusedByName_andARepeatOfOneIsNot() {
        assertRefused(script(List.of("--mem", "4", "--deadline", "20", "--repeat", "2"), "ops/check.sh"), "script: --repeat is refused");
        assertThat(script(List.of("--mem", "4", "--deadline", "20", "--repeat", "1"), "ops/check.sh").code()).isZero();
    }

    @Test
    void memAndDeadline_areRequiredByName() {
        assertRefused(script(List.of("--deadline", "20"), "ops/check.sh"), "script needs --mem");
        assertRefused(script(List.of("--mem", "4"), "ops/check.sh"), "script needs --deadline");
    }

    @Test
    void aFixedPathBelowTmp_isRefused_andTheControllerGetsNoRequest() throws Exception {
        Files.writeString(work.resolve("ops/tmp.sh"), "bash ops/check.sh\necho > /tmp/run.log\n");
        FixtureRepo.commitAll(work, "tmp");

        assertRefused(sized("ops/tmp.sh"), "ops/tmp.sh:2: /tmp/run.log", "$TMPDIR");
    }

    @Test
    void theSynopsis_namesTheVerb() {
        assertThat(Cli.run(List.of()).err()).contains("|script|");
    }

    private void assertRefused(Cli.Answer answer, String... named) {
        assertThat(controller.requests()).as("the controller got no request").isEmpty();
        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(30);
        assertThat(answer.err()).contains(named);
    }

    private Cli.Answer sized(String... command) {
        return script(List.of("--mem", "4", "--deadline", "20"), command);
    }

    private Cli.Answer script(List<String> flags, String... command) {
        var args = new ArrayList<>(List.of("script", "--src", work.toString(), "--repo", "o/r", "--lane", "lane-a"));

        args.addAll(flags);
        args.add("--");
        args.addAll(List.of(command));

        return Cli.run(args, Result.success(env()));
    }

    private Env env() {
        var client = ControllerClient.controllerClient(controller.link(), "k", FakeController.READ);

        return Env.env(client,
                       client,
                       () -> Instant.parse("2026-12-22T10:00:00Z"),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       GitSources.GIT,
                       ProtocolSubmitCodec.PROTOCOL);
    }
}
