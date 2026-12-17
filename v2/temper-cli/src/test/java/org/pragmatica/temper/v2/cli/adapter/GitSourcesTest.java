package org.pragmatica.temper.v2.cli.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.Sources;
import org.pragmatica.temper.v2.protocol.spec.WorkspaceConfinement;

import static org.assertj.core.api.Assertions.assertThat;

/// TK2 on the CLI side, with real git: the bundle is `<base>..HEAD` of the working directory, ends on the sha of `HEAD`, and applies
/// on a clone that holds the base; a base git does not know, or a directory that is no repository, is a usage refusal that
/// names what git said.
class GitSourcesTest {
    private static final String REPO = "o/r";

    @TempDir
    Path directory;

    private Path work;
    private String base;
    private String head;

    @BeforeEach
    void repository() throws Exception {
        work = Files.createDirectories(directory.resolve("work"));
        git(work, "init", "-q", "-b", "main");
        Files.writeString(work.resolve("a.txt"), "one\n");
        base = commit("base");
        // #387: a clone's base is a pushed commit, held by a remote-tracking ref of the remote that names --repo
        git(work, "remote", "add", "origin", "https://github.com/o/r.git");
        git(work, "update-ref", "refs/remotes/origin/main", base);
        Files.writeString(work.resolve("a.txt"), "two\n");
        commit("second");
        Files.writeString(work.resolve("b.txt"), "three\n");
        head = commit("third");
    }

    @Test
    void bundle_endsOnTheHeadSha_andAppliesOnACloneThatHoldsTheBase() throws Exception {
        var bundle = bundled(base);

        assertThat(bundle.head()).isEqualTo(head);

        var file = Files.write(directory.resolve("x.bundle"), bundle.content());
        var clone = bareClone("clone");

        git(work, "branch", "at-base", base);
        git(clone, "fetch", "-q", work.toString(), "at-base:refs/heads/main");
        git(clone, "bundle", "verify", file.toString());
        assertThat(git(clone, "bundle", "list-heads", file.toString())).contains(head + " HEAD");
    }

    @Test
    void bundle_doesNotApplyWhereTheBaseIsMissing() throws Exception {
        var bundle = bundled(base);
        var file = Files.write(directory.resolve("y.bundle"), bundle.content());
        var empty = bareClone("empty");
        var verify = new ProcessBuilder("git", "-C", empty.toString(), "bundle", "verify", file.toString()).redirectErrorStream(true).start();

        assertThat(new String(verify.getInputStream().readAllBytes())).contains("prerequisite");
        assertThat(verify.waitFor()).isNotZero();
    }

    private Sources.Bundle bundled(String since) {
        var result = GitSources.GIT.bundle(work.toString(), since, REPO);

        assertThat(result.isSuccess()).as("bundle since " + since + ": " + result.fold(cause -> cause.message(), _ -> "")).isTrue();
        return result.unwrap();
    }

    private Path bareClone(String name) throws Exception {
        var clone = directory.resolve(name);

        git(directory, "init", "-q", "--bare", clone.toString());

        return clone;
    }

    @Test
    void bundle_ofABaseGitDoesNotKnow_isUsageNamingGitsText() {
        var failure = GitSources.GIT.bundle(work.toString(), "no-such-rev", REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains("no-such-rev");
    }

    @Test
    void bundle_ofADirectoryThatIsNoRepository_isUsage() throws Exception {
        var plain = Files.createDirectories(directory.resolve("plain"));

        var failure = GitSources.GIT.bundle(plain.toString(), "main", REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
    }

    @Test
    void bundle_ofABaseNoRemoteTrackingRefHolds_isUsage30NamingTheCommit() throws Exception {
        var local = git(work, "rev-parse", "HEAD~1").strip();

        var failure = GitSources.GIT.bundle(work.toString(), local, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).as("a base the host's mirror cannot have is refused at submit").isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains(local.substring(0, 12)).contains("--base");
    }

    @Test
    void bundle_ofABaseAtTheRemoteTip_passes() throws Exception {
        var tip = git(work, "rev-parse", "HEAD~1").strip();

        git(work, "update-ref", "refs/remotes/origin/main", tip);

        assertThat(bundled(tip).head()).isEqualTo(head);
    }

    @Test
    void bundle_ofABaseBehindTheRemoteTip_passes() throws Exception {
        git(work, "update-ref", "refs/remotes/origin/main", head);

        assertThat(bundled(base).head()).isEqualTo(head);
    }

    @Test
    void bundle_inACloneWithNoRemoteTrackingRef_isRefusedNamingTheBase() throws Exception {
        git(work, "update-ref", "-d", "refs/remotes/origin/main");

        var failure = GitSources.GIT.bundle(work.toString(), base, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains(base.substring(0, 12));
    }

    /// #387 revise: the host mirrors only the repository `--repo` names, so a commit held only by another remote (a fork) is one the mirror cannot have.
    @Test
    void bundle_ofABaseOnlyAForkRemoteHolds_isRefusedNamingTheCommit() throws Exception {
        git(work, "remote", "add", "fork", "https://github.com/someone/r.git");
        git(work, "update-ref", "refs/remotes/fork/main", head);

        var local = git(work, "rev-parse", "HEAD~1").strip();
        var failure = GitSources.GIT.bundle(work.toString(), local, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).as("held by refs/remotes/fork/* only, the mirror of o/r cannot have it").isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains(local.substring(0, 12)).contains("origin=https://github.com/o/r.git").doesNotContain("someone");
    }

    /// The bundle-level other-host case: a gitlab remote of the same path holds the commit, the github remote does not, so the host's mirror (github.com only) cannot have it.
    @Test
    void bundle_ofABaseOnlyAnOtherHostRemoteOfTheSamePathHolds_isRefused() throws Exception {
        git(work, "remote", "add", "gitlab", "https://gitlab.com/o/r.git");
        git(work, "update-ref", "refs/remotes/gitlab/main", head);

        var local = git(work, "rev-parse", "HEAD~1").strip();
        var failure = GitSources.GIT.bundle(work.toString(), local, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).as("held by refs/remotes/gitlab/* only").isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains(local.substring(0, 12)).doesNotContain("gitlab");
    }

    @Test
    void bundle_ofABaseNoRemoteNamesRepoFor_isRefusedNamingRepoAndTheRemotesSeen() throws Exception {
        git(work, "remote", "set-url", "origin", "https://user:secret-token@github.com/other/thing.git");

        var failure = GitSources.GIT.bundle(work.toString(), base, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains("--repo o/r").contains("origin=https://github.com/other/thing.git").doesNotContain("secret-token");
    }

    @Test
    void bundle_inACloneWithNoRemoteAtAll_isRefusedNamingRepoAndNoRemotes() throws Exception {
        git(work, "remote", "remove", "origin");

        var failure = GitSources.GIT.bundle(work.toString(), base, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(failure.message()).contains("--repo o/r").contains("remotes seen: none");
    }

    @Test
    void bundle_whenSeveralRemotesNameRepo_acceptsTheRefsOfAnyOfThem() throws Exception {
        git(work, "update-ref", "-d", "refs/remotes/origin/main");
        git(work, "remote", "add", "upstream", "git@github.com:o/r.git");
        git(work, "update-ref", "refs/remotes/upstream/main", base);

        assertThat(bundled(base).head()).isEqualTo(head);
    }

    @Test
    void bundle_matchesTheRemoteUrlInEveryFormGitHubShows() throws Exception {
        for (var url : List.of("git@github.com:o/r.git", "ssh://git@github.com/o/r", "https://github.com/O/R/", "https://user:token@github.com/o/R.git", "git@github.com:o/r", "ssh://git@github.com:22/o/r.git", "git://github.com/o/r.git")) {
            git(work, "remote", "set-url", "origin", url);

            assertThat(bundled(base).head()).as("remote url " + url.replaceFirst("//[^/@]*@", "//")).isEqualTo(head);
        }
    }

    @Test
    void bundle_doesNotMatchARemoteAtAnotherHostWithTheSamePath() throws Exception {
        for (var url : List.of("https://gitlab.com/o/r.git", "git@gitlab.com:o/r.git", "ssh://git@github.com.evil.example/o/r", "https://example.org/github.com/o/r")) {
            git(work, "remote", "set-url", "origin", url);

            var failure = GitSources.GIT.bundle(work.toString(), base, REPO).fold(cause -> cause, _ -> null);

            assertThat(failure).as("the host mirrors github.com only: " + url).isInstanceOf(Refusal.class);
            assertThat(failure.message()).contains("--repo o/r");
        }
    }

    @Test
    void bundle_doesNotMatchARemoteWhoseRepoNameOnlyEndsLikeRepo() throws Exception {
        git(work, "remote", "set-url", "origin", "https://github.com/o/other-r.git");

        var failure = GitSources.GIT.bundle(work.toString(), base, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(failure.message()).contains("--repo o/r");
    }

    /// The documented limit: the check reads the local tracking refs and never fetches, so a ref the server has since dropped still passes.
    @Test
    void bundle_ofABaseASinceMovedServerNoLongerHolds_stillPassesOnTheStaleTrackingRef() throws Exception {
        var server = Files.createDirectories(directory.resolve("srv/o")).resolve("r.git");

        git(directory, "init", "-q", "--bare", "-b", "main", server.toString());
        git(work, "branch", "pushed", base);
        git(work, "push", "-q", server.toString(), "pushed:refs/heads/main");
        git(work, "fetch", "-q", server.toString(), "refs/heads/main:refs/remotes/origin/main");
        git(server, "update-ref", "-d", "refs/heads/main");
        git(server, "gc", "-q", "--prune=now");

        assertThat(git(work, "for-each-ref", "refs/remotes/origin/main")).as("the clone still holds the stale ref").contains(base);
        assertThat(bundled(base).head()).as("no fetch (origin is github.com here, unreachable): the stale ref passes").isEqualTo(head);
    }

    @Test
    void bundle_inAShallowCloneOfTheRemote_passesWhenTheBoundaryIsAtATrackingRef() throws Exception {
        var shallow = shallowCloneOfTwoCommits();

        assertThat(GitSources.GIT.bundle(shallow.toString(), "HEAD~1", REPO).isSuccess()).as("the shallow boundary is what origin/main holds").isTrue();
    }

    @Test
    void bundle_inAShallowCloneWithALocalCommitOnTop_refusesTheLocalBase() throws Exception {
        var shallow = shallowCloneOfTwoCommits();
        var local = commitIn(shallow, "local-1");

        commitIn(shallow, "local-2");

        var failure = GitSources.GIT.bundle(shallow.toString(), local, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains(local.substring(0, 12));
    }

    private Path shallowCloneOfTwoCommits() throws Exception {
        var server = Files.createDirectories(directory.resolve("srv/o")).resolve("r.git");

        git(directory, "init", "-q", "--bare", "-b", "main", server.toString());
        git(work, "push", "-q", server.toString(), "HEAD:refs/heads/main");

        var shallow = directory.resolve("shallow");

        git(directory, "clone", "-q", "--depth", "2", "file://" + server, shallow.toString());
        git(shallow, "remote", "set-url", "origin", "https://github.com/o/r.git");

        return shallow;
    }

    private static String commitIn(Path in, String name) throws Exception {
        Files.writeString(in.resolve(name + ".txt"), name + "\n");
        git(in, "add", "-A");
        git(in, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", name);

        return git(in, "rev-parse", "HEAD").strip();
    }

    @Test
    void bundle_ofABaseThatIsHead_isAnEmptyRangeGitRefuses() {
        var failure = GitSources.GIT.bundle(work.toString(), head, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).as("git refuses to create an empty bundle").isInstanceOf(Refusal.class);
        assertThat(failure.message()).containsIgnoringCase("empty");
    }

    @Test
    void bundle_ofATreeWithAnUncommittedEdit_isUsage30NamingTheCountOfChangedPaths() throws Exception {
        Files.writeString(work.resolve("a.txt"), "edited, not committed\n");

        var failure = GitSources.GIT.bundle(work.toString(), base, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).as("an uncommitted edit is refused, never silently left out of the bundle").isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains("1 changed path");
    }

    @Test
    void bundle_ofATreeWithAnUntrackedFileAndAStagedOne_countsEveryChangedPath() throws Exception {
        Files.writeString(work.resolve("untracked.txt"), "never bundled\n");
        Files.writeString(work.resolve("staged.txt"), "staged\n");
        git(work, "add", "staged.txt");

        var failure = GitSources.GIT.bundle(work.toString(), base, REPO).fold(cause -> cause, _ -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains("2 changed paths");
    }

    private static final String FIXED = ".temper/mutants.json";

    private String definitionsText() {
        return GitSources.GIT.definitions(work.toString(), work.resolve(FIXED).toString()).fold(cause -> "refused: " + cause.message(), text -> text);
    }

    /// #406 (v421a F2): the agent refuses a definitions file that is a link or lies behind a link leading out (`WorkspaceFiles`), so submit refuses it with the agent's own text (`WorkspaceConfinement.OUTSIDE`), code 30.
    private void assertRefusedAsOutside() {
        var failure = GitSources.GIT.definitions(work.toString(), work.resolve(FIXED).toString()).fold(cause -> cause, text -> null);

        assertThat(failure).as("submit must refuse what the agent refuses, got: " + definitionsText()).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains(WorkspaceConfinement.OUTSIDE.apply(FIXED).message());
    }

    @Test
    void definitions_ofARegularFile_areItsText() throws Exception {
        Files.createDirectories(work.resolve(".temper"));
        Files.writeString(work.resolve(FIXED), "{\"mutants\":[]}");

        assertThat(definitionsText()).isEqualTo("{\"mutants\":[]}");
    }

    @Test
    void definitions_ofASymlinkedFile_areRefusedAsTheAgentRefusesThem() throws Exception {
        var outside = Files.writeString(directory.resolve("outside.json"), "{\"mutants\":[]}");

        Files.createDirectories(work.resolve(".temper"));
        Files.createSymbolicLink(work.resolve(FIXED), outside);

        assertRefusedAsOutside();
    }

    @Test
    void definitions_ofASymlinkedFileInsideTheTree_areRefusedToo() throws Exception {
        var inside = Files.writeString(work.resolve("elsewhere.json"), "{\"mutants\":[]}");

        Files.createDirectories(work.resolve(".temper"));
        Files.createSymbolicLink(work.resolve(FIXED), inside);

        assertRefusedAsOutside();
    }

    @Test
    void definitions_behindASymlinkedDirectoryLeadingOut_areRefusedAsTheAgentRefusesThem() throws Exception {
        var outside = Files.createDirectories(directory.resolve("outside-dir"));

        Files.writeString(outside.resolve("mutants.json"), "{\"mutants\":[]}");
        Files.createSymbolicLink(work.resolve(".temper"), outside);

        assertRefusedAsOutside();
    }

    @Test
    void definitions_behindASymlinkedDirectoryThatStaysInside_areRead() throws Exception {
        var inside = Files.createDirectories(work.resolve("real-temper"));

        Files.writeString(inside.resolve("mutants.json"), "{\"mutants\":[]}");
        Files.createSymbolicLink(work.resolve(".temper"), inside);

        assertThat(definitionsText()).isEqualTo("{\"mutants\":[]}");
    }

    /// #451: the file is asked of the commit's tree, not of the disk.
    @Test
    void holds_aCommittedFile_passes_andTheSameFileOnlyOnDisk_isRefusedNamingPathAndSha() throws Exception {
        Files.createDirectories(work.resolve(".temper"));
        Files.writeString(work.resolve(FIXED), "{\"mutants\":[]}");

        var onDiskOnly = GitSources.GIT.holds(work.toString(), head, FIXED).fold(cause -> cause, unit -> null);

        assertThat(onDiskOnly).isInstanceOf(Refusal.class);
        assertThat(((Refusal) onDiskOnly).code()).isEqualTo(30);
        assertThat(onDiskOnly.message()).contains(FIXED).contains(head);

        var withFile = commit("with the definitions");

        assertThat(GitSources.GIT.holds(work.toString(), withFile, FIXED).isSuccess()).isTrue();
        assertThat(GitSources.GIT.holds(work.toString(), head, FIXED).isSuccess()).as("the older sha still lacks it").isFalse();
    }

    @Test
    void holds_aShaTheRepositoryDoesNotHold_isRefusedAsNotInTheLocalRepo() {
        var sha = "0123456789abcdef0123456789abcdef01234567";
        var failure = GitSources.GIT.holds(work.toString(), sha, FIXED).fold(cause -> cause, unit -> null);

        assertThat(failure).isInstanceOf(Refusal.class);
        assertThat(((Refusal) failure).code()).isEqualTo(30);
        assertThat(failure.message()).contains("not in the local repo").contains(sha);
    }

    private String commit(String message) throws Exception {
        git(work, "add", "-A");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", message);

        return git(work, "rev-parse", "HEAD").strip();
    }

    private static String git(Path in, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", in.toString(),
                                                                // #288: no background git (maintenance, gc --auto) in a fixture repo
                                                                "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"));

        command.addAll(List.of(args));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + output).isZero();
        return output;
    }
}
