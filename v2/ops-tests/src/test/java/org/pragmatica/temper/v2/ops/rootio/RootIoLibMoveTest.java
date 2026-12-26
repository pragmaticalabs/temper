package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// The two verbs of the LIB move (#307): `is-ancestor` (ancestry read from the source's raw commit objects) and `exchange` (two sibling directories swapped in ONE
/// renameat2 step, so LIB is the old tree or the new one). Each test names the line it pins.
class RootIoLibMoveTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int ABSENT = 10;
    static final int REFUSE = 12;
    static final int FAIL = 13;
    static final String LIVE = "/usr/local/lib/temper-v2";
    static final String BESIDE = LIVE + ".prev";

    @TempDir
    Path tmp;

    RootIoFixture fx;
    Path repo;
    String c1;
    String c2;
    String c3;
    String side;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        repo = Files.createDirectories(tmp.resolve("src"));
        git("init", "-q", "-b", "main");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        c1 = commit("one");
        c2 = commit("two");
        c3 = commit("three");
        git("checkout", "-q", "--orphan", "side");
        side = commit("unrelated");
    }

    private String commit(String name) throws Exception {
        Files.writeString(repo.resolve(name), name + "\n");
        git("add", "-A");
        git("commit", "-q", "-m", name);
        return git("rev-parse", "HEAD");
    }

    private String git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("/usr/bin/git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-C", repo.toString()));

        command.addAll(List.of(args));
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var outFile = Files.createTempFile(tmp, "git", ".out");

        builder.redirectErrorStream(true);
        builder.redirectOutput(outFile.toFile());
        var process = HermeticProcess.start(builder);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        var text = Files.readString(outFile);

        assertThat(process.exitValue()).as(String.join(" ", args) + ": " + text).isZero();
        for (var dir : List.of(repo, repo.resolve(".git"), repo.resolve(".git/objects"))) {
            if (Files.isDirectory(dir)) {
                var perms = Files.getPosixFilePermissions(dir);

                perms.removeAll(List.of(PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_WRITE));
                Files.setPosixFilePermissions(dir, perms);
            }
        }
        return text.strip();
    }

    private RootIoFixture.Out ancestor(String ancestor, String descendant) throws Exception {
        return fx.call().run("is-ancestor", "--src", repo.toString(), "--ancestor", ancestor, "--descendant", descendant);
    }

    @Test
    void anOlderCommitOfTheSameLineIsAnAncestor() throws Exception {
        var near = ancestor(c2, c3);
        var far = ancestor(c1, c3);

        assertThat(near.rc()).as("<<is-ancestor parent>> " + near.err()).isEqualTo(OK);
        assertThat(far.rc()).as("<<is-ancestor grandparent>> " + far.err()).isEqualTo(OK);
    }

    @Test
    void aNewerCommitTheSameCommitAndAnUnrelatedCommitAreNotAncestors() throws Exception {
        assertThat(ancestor(c3, c1).rc()).as("<<is-ancestor: a descendant is not an ancestor>>").isEqualTo(ABSENT);
        assertThat(ancestor(c3, c3).rc()).as("<<is-ancestor: strict, a commit is not its own ancestor>>").isEqualTo(ABSENT);
        assertThat(ancestor(side, c3).rc()).as("<<is-ancestor: an unrelated root is not an ancestor>>").isEqualTo(ABSENT);
        assertThat(ancestor(c1, side).rc()).as("<<is-ancestor: not through an unrelated line>>").isEqualTo(ABSENT);
    }

    @Test
    void aCommitTheSourceDoesNotHoldIsARefuseNeverANo() throws Exception {
        var out = ancestor("1".repeat(40), c3);

        assertThat(out.rc()).as("<<is-ancestor of an absent commit>> " + out.err()).isEqualTo(REFUSE);
    }

    @Test
    void aRefOrAnAbbreviationIsUsageAndNothingIsRead() throws Exception {
        assertThat(ancestor(c1, c3).rc()).as("<<is-ancestor answers the full-sha form (control)>>").isEqualTo(OK);
        assertThat(ancestor("main", c3).rc()).as("<<is-ancestor refuses a ref>>").isEqualTo(USAGE);
        assertThat(ancestor(c1.substring(0, 8), c3).rc()).as("<<is-ancestor refuses an abbreviation>>").isEqualTo(USAGE);
    }

    @Test
    void isAncestorOnlyReadsSoPlanModeRunsIt() throws Exception {
        var raw = fx.call().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-anchor", fx.base.toString(), "--seam-uid", Integer.toString(fx.uid), "--plan",
                                "is-ancestor", "--src", repo.toString(), "--ancestor", c1, "--descendant", c3);

        assertThat(raw.rc()).as("<<is-ancestor is a read verb under --plan>> " + raw.err()).isEqualTo(OK);
    }

    private void libs() throws Exception {
        fx.file(LIVE + "/marker", "live\n");
        fx.file(BESIDE + "/marker", "beside\n");
    }

    private String marker(String dir) throws IOException {
        return Files.readString(fx.root.resolve(dir.substring(1) + "/marker"));
    }

    @Test
    void exchangeSwapsTheTwoTreesWholeAndTheSameCallUndoesIt() throws Exception {
        libs();

        var swap = fx.call().run("exchange", BESIDE, LIVE);

        assertThat(swap.rc()).as("<<exchange>> " + swap.err()).isEqualTo(OK);
        assertThat(marker(LIVE)).as("<<LIVE holds what BESIDE held>>").isEqualTo("beside\n");
        assertThat(marker(BESIDE)).as("<<BESIDE keeps the old tree>>").isEqualTo("live\n");

        var undo = fx.call().run("exchange", BESIDE, LIVE);

        assertThat(undo.rc()).as("<<exchange undo>> " + undo.err()).isEqualTo(OK);
        assertThat(marker(LIVE)).as("<<undone>>").isEqualTo("live\n");
    }

    @Test
    void aPairThatIsNotTheLibPairIsRefusedAndNothingChanges() throws Exception {
        libs();
        fx.file("/usr/local/lib/other/marker", "other\n");

        for (var args : List.of(List.of(LIVE, BESIDE), List.of(BESIDE, "/usr/local/lib/other"), List.of("/usr/local/lib/other", LIVE))) {
            var out = fx.call().run("exchange", args.get(0), args.get(1));

            assertThat(out.rc()).as("<<exchange refuses %s>> %s".formatted(args, out.err())).isEqualTo(REFUSE);
        }
        assertThat(marker(LIVE)).as("<<LIVE untouched>>").isEqualTo("live\n");
        assertThat(marker(BESIDE)).as("<<BESIDE untouched>>").isEqualTo("beside\n");
    }

    @Test
    void aMissingOrLinkedOrWritableTreeIsRefusedAndNothingChanges() throws Exception {
        libs();
        Files.setPosixFilePermissions(fx.root.resolve(BESIDE.substring(1)), java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxr-x"));

        var writable = fx.call().run("exchange", BESIDE, LIVE);

        assertThat(writable.rc()).as("<<exchange refuses a group-writable tree>> " + writable.err()).isEqualTo(REFUSE);
        Files.setPosixFilePermissions(fx.root.resolve(BESIDE.substring(1)), java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));

        var live = fx.root.resolve(LIVE.substring(1));
        var parked = fx.root.resolve("parked");

        Files.move(fx.root.resolve(BESIDE.substring(1)), parked);

        var missing = fx.call().run("exchange", BESIDE, LIVE);

        assertThat(missing.rc()).as("<<exchange refuses an absent BESIDE>> " + missing.err()).isEqualTo(REFUSE);
        Files.createSymbolicLink(fx.root.resolve(BESIDE.substring(1)), parked);

        var linked = fx.call().run("exchange", BESIDE, LIVE);

        assertThat(linked.rc()).as("<<exchange refuses a link>> " + linked.err()).isEqualTo(REFUSE);
        assertThat(Files.readString(live.resolve("marker"))).as("<<LIVE untouched>>").isEqualTo("live\n");
    }

    @Test
    void aStopBeforeTheExchangeLeavesTheOldTreeWholeAndNamesTheChange() throws Exception {
        libs();

        var out = fx.call().termAfter(1).run("exchange", BESIDE, LIVE);

        assertThat(out.rc()).as("<<exchange stopped after the note: FAIL naming the change>> " + out.err()).isEqualTo(FAIL);
        assertThat(out.err()).as("<<the stop names what may have changed>>").contains("may have changed").contains("exchanged");
        assertThat(marker(LIVE)).as("<<LIVE is the old tree, whole>>").isEqualTo("live\n");
        assertThat(marker(BESIDE)).as("<<BESIDE is untouched>>").isEqualTo("beside\n");
    }
}
