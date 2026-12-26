package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io show-from-commit --src DIR --commit SHA [--subdir P] (--list | PATH)` (C-B5-GAPS2 Q3): the read-only twin of install-from-commit.
/// It prints one file of the tree of a commit, or the list of the files (`MODE PATH`, sorted), read from git objects root-io hashes itself,
/// never from the working tree, and it changes nothing on the host. Every test names the line it pins.
class RootIoShowTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int ABSENT = 10;
    static final int REFUSE = 12;
    static final String GIT = "/usr/bin/git";

    @TempDir
    Path tmp;

    RootIoFixture fx;
    Path repo;
    String commit;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        repo = Files.createDirectories(tmp.resolve("src"));
        gitInitQuiet();
        Files.writeString(repo.resolve("a.txt"), "one\n");
        Files.createDirectories(repo.resolve("ops/v2"));
        Files.write(repo.resolve("ops/v2/bin"), new byte[] {0, 1, (byte) 255, 'x'});
        repo.resolve("ops/v2/bin").toFile().setExecutable(true);
        Files.writeString(repo.resolve("ops/v2/rows"), "id: c1\n");
        commitAll("c1");
    }

    private void commitAll(String message) throws Exception {
        git("add", "-A");
        git("commit", "-q", "-m", message);
        commit = git("rev-parse", "HEAD");
    }

    @Test
    void theFixtureRepoRunsNoBackgroundGit() throws Exception {
        for (var q : List.of(List.of("gc.auto", "0"), List.of("maintenance.auto", "false"), List.of("gc.autoDetach", "false"))) {
            assertThat(git("config", "--get", q.get(0))).as("<<RootIo fixture repo " + q.get(0) + ">>").isEqualTo(q.get(1));
        }
    }

    /// #288: no background git (maintenance, gc --auto) may run in a fixture repo: it creates and deletes files under .git while a test walks the tree.
    private void gitInitQuiet() throws IOException, InterruptedException {
        git("init", "-q");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
    }

    private String git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(GIT, "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-C", repo.toString()));

        command.addAll(List.of(args));
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var outFile = Files.createTempFile(tmp, "git", ".out");

        builder.redirectErrorStream(true);
        builder.redirectOutput(outFile.toFile());
        var process = HermeticProcess.start(builder);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        var text = Files.readString(outFile);

        assertThat(process.exitValue()).as(String.join(" ", args) + ": " + text).isZero();
        sealed(repo, repo.resolve(".git"), repo.resolve(".git/objects"));
        return text.strip();
    }

    private static void sealed(Path... dirs) throws IOException {
        for (var dir : dirs) {
            if (Files.isDirectory(dir)) {
                var perms = Files.getPosixFilePermissions(dir);

                perms.removeAll(List.of(PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_WRITE));
                Files.setPosixFilePermissions(dir, perms);
            }
        }
    }

    private RootIoFixture.Out show(String... tail) throws Exception {
        var args = new ArrayList<>(List.of("show-from-commit", "--src", repo.toString(), "--commit", commit));

        args.addAll(List.of(tail));
        return fx.call().run(args.toArray(String[]::new));
    }

    private List<String> hostFiles() throws IOException {
        try (Stream<Path> all = Files.walk(fx.root)) {
            return all.map(p -> fx.root.relativize(p) + " " + p.toFile().lastModified()).sorted().toList();
        }
    }

    @Test
    void aFileOfTheCommitIsPrintedByteForByte() throws Exception {
        var out = show("ops/v2/rows");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<the committed bytes, no newline added>>").isEqualTo("id: c1\n");
    }

    @Test
    void binaryBytesArePrintedExactly() throws Exception {
        var raw = fx.call().raw("/bin/sh", "-c", fx.rootIo + " --root " + fx.root + " --seam-anchor " + fx.base + " --seam-uid " + fx.uid
                                                   + " show-from-commit --src " + repo + " --commit " + commit + " ops/v2/bin | od -An -tu1");

        assertThat(raw.out().trim()).as("<<NUL, 0xFF and the last byte survive>>").isEqualTo("0   1 255 120");
    }

    @Test
    void theWorkingTreeIsNeverRead() throws Exception {
        Files.writeString(repo.resolve("ops/v2/rows"), "EDITED\n");
        Files.writeString(repo.resolve("ops/v2/untracked"), "U\n");

        var edited = show("ops/v2/rows");
        var untracked = show("ops/v2/untracked");

        assertThat(edited.out()).as("<<commit, not working tree>>").isEqualTo("id: c1\n");
        assertThat(untracked.rc()).as("<<untracked is not in the commit>>").isEqualTo(ABSENT);
        assertThat(untracked.out()).isEmpty();
    }

    @Test
    void theListIsSortedWithModesAndHoldsOnlyTheCommit() throws Exception {
        Files.writeString(repo.resolve("untracked"), "U\n");

        var out = show("--list");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<MODE PATH, sorted, 0755 for an executable>>").isEqualTo("0644 a.txt\n0755 ops/v2/bin\n0644 ops/v2/rows\n");
    }

    @Test
    void aSubdirMakesPathsRelativeToIt() throws Exception {
        var file = show("--subdir", "ops/v2", "rows");
        var list = show("--subdir", "ops/v2", "--list");

        assertThat(file.out()).as("<<path under the subdir>>").isEqualTo("id: c1\n");
        assertThat(list.out()).as("<<list under the subdir>>").isEqualTo("0755 bin\n0644 rows\n");
        assertThat(show("--subdir", "ops/v2", "a.txt").rc()).as("<<a file outside the subdir is absent>>").isEqualTo(ABSENT);
        assertThat(show("--subdir", "nodir", "--list").rc()).as("<<no files under a missing subdir>>").isEqualTo(REFUSE);
    }

    @Test
    void aPathNotInTheCommitIsAbsentAndPrintsNothing() throws Exception {
        var out = show("ops/v2/missing");

        assertThat(out.rc()).as(out.err()).isEqualTo(ABSENT);
        assertThat(out.out()).isEmpty();
    }

    @ParameterizedTest(name = "path {0} is refused")
    @ValueSource(strings = {"../a.txt", "ops/../a.txt", "ops/v2/"})
    void aPathThatEscapesOrNamesADirectoryIsRefused(String path) throws Exception {
        var out = show(path);

        assertThat(out.rc()).as("<<%s is a refusal, not a lookup>> %s", path, out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).as("<<nothing printed for %s>>", path).isEmpty();
    }

    @Test
    void aRefIsAUsageError() throws Exception {
        for (var ref : List.of("HEAD", "main", commit.substring(0, 12), commit.toUpperCase())) {
            var out = fx.call().run("show-from-commit", "--src", repo.toString(), "--commit", ref, "a.txt");

            assertThat(out.rc()).as("<<%s>> %s", ref, out.err()).isEqualTo(USAGE);
            assertThat(out.out()).isEmpty();
        }
    }

    @Test
    void missingOrConflictingArgumentsAreUsageErrors() throws Exception {
        assertThat(fx.call().run("show-from-commit", "--commit", commit, "a.txt").rc()).as("<<no --src>>").isEqualTo(USAGE);
        assertThat(fx.call().run("show-from-commit", "--src", repo.toString(), "a.txt").rc()).as("<<no --commit>>").isEqualTo(USAGE);
        assertThat(show().rc()).as("<<no PATH and no --list>>").isEqualTo(USAGE);
        assertThat(show("--list", "a.txt").rc()).as("<<both>>").isEqualTo(USAGE);
        assertThat(show("a.txt", "b.txt").rc()).as("<<two paths>>").isEqualTo(USAGE);
        assertThat(show("--nope", "a.txt").rc()).as("<<unknown option>>").isEqualTo(USAGE);
        assertThat(show("--nope").rc()).as("<<an unknown option alone is not taken for the path>>").isEqualTo(USAGE);
    }

    @Test
    void aPathIsMatchedWholeNeverBySuffix() throws Exception {
        var tail = show("rows");
        var middle = show("v2/rows");

        assertThat(tail.rc()).as("<<rows is not ops/v2/rows>> " + tail.err()).isEqualTo(ABSENT);
        assertThat(tail.out()).isEmpty();
        assertThat(middle.rc()).as("<<v2/rows is not ops/v2/rows>> " + middle.err()).isEqualTo(ABSENT);
        assertThat(show("ops/v2/rows").rc()).as("<<the whole path is found>>").isEqualTo(OK);
    }

    @Test
    void aCommitThatIsNotInTheSourceIsRefused() throws Exception {
        commit = "0".repeat(40);
        var out = show("a.txt");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aSymlinkEntryInTheCommitIsRefusedAndNothingIsPrinted() throws Exception {
        Files.createSymbolicLink(repo.resolve("link"), Path.of("/etc/passwd"));
        commitAll("a link");

        var one = show("a.txt");
        var all = show("--list");

        assertThat(one.rc()).as("<<the whole tree is proven before one file is answered>> " + one.err()).isEqualTo(REFUSE);
        assertThat(one.out()).isEmpty();
        assertThat(all.rc()).isEqualTo(REFUSE);
        assertThat(all.out()).isEmpty();
    }

    @Test
    void aSourceWithAlternatesIsRefused() throws Exception {
        Files.writeString(repo.resolve(".git/objects/info/alternates"), "/elsewhere\n");

        var out = show("a.txt");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aSourceObjectsDirectoryWritableByOthersIsRefused() throws Exception {
        Files.setPosixFilePermissions(repo.resolve(".git/objects"), java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxrwx"));

        var out = show("a.txt");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void itChangesNothingOnTheHostAndNotesNoChange() throws Exception {
        var before = hostFiles();
        var out = show("--list");
        var one = show("a.txt");

        assertThat(hostFiles()).as("<<read-only: the root is byte-for-byte as it was>>").isEqualTo(before);
        assertThat(out.err() + one.err()).as("<<no change entry>>").doesNotContain("may have changed");
    }

    @ParameterizedTest(name = "name char U+{0}")
    @ValueSource(strings = {"000A", "000D", "2028", "2029", "000B", "0085", "0001", "007F", "0090"})
    void aTreeNameWithALineBreakIsRefusedInTheListAndInShowAndNothingIsPrinted(String codePoint) throws Exception {
        Files.writeString(repo.resolve("ops/v2/x" + new String(Character.toChars(Integer.parseInt(codePoint, 16))) + "y"), "named for a second line\n");
        commitAll("a name with a line break");

        var all = show("--list");
        var one = show("a.txt");

        assertThat(all.rc()).as("<<U+%s in a tree name: --list>> %s", codePoint, all.err()).isEqualTo(REFUSE);
        assertThat(all.out()).as("<<U+%s --list prints nothing>>", codePoint).isEmpty();
        assertThat(one.rc()).as("<<U+%s in a tree name: show PATH>> %s", codePoint, one.err()).isEqualTo(REFUSE);
        assertThat(one.out()).as("<<U+%s show prints nothing>>", codePoint).isEmpty();
    }

    @Test
    void aDirectoryNameTwiceInTheRootTreeIsRefusedWhenASubdirIsWalked() throws Exception {
        var ops = git("rev-parse", "HEAD:ops");
        var raw = new java.io.ByteArrayOutputStream();

        for (var i = 0; i < 2; i++) {
            raw.write("40000 ops\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            raw.write(java.util.HexFormat.of().parseHex(ops));
        }

        var treeFile = Files.write(tmp.resolve("dup-tree"), raw.toByteArray());
        var tree = git("hash-object", "-t", "tree", "-w", "--literally", treeFile.toString());

        commit = git("commit-tree", tree, "-m", "ops twice");

        var out = show("--subdir", "ops/v2", "--list");

        assertThat(out.rc()).as("<<G4 a duplicate directory name is refused>> %s%n%s", out.err(), out.out()).isEqualTo(REFUSE);
        assertThat(out.out()).as("<<G4 prints nothing>>").isEmpty();
    }

    @Test
    void aDirectoryNameTwiceAtTheTopLevelOfTheWalkedTreeIsRefused() throws Exception {
        var ops = git("rev-parse", "HEAD:ops");
        var raw = new java.io.ByteArrayOutputStream();

        for (var i = 0; i < 2; i++) {
            raw.write("40000 ops\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            raw.write(java.util.HexFormat.of().parseHex(ops));
        }

        var treeFile = Files.write(tmp.resolve("dup-top-tree"), raw.toByteArray());
        var tree = git("hash-object", "-t", "tree", "-w", "--literally", treeFile.toString());

        commit = git("commit-tree", tree, "-m", "ops twice at the top");

        var out = show("--list");

        assertThat(out.rc()).as("<<G4 a duplicate directory name at the top level is refused>> %s%n%s", out.err(), out.out()).isEqualTo(REFUSE);
        assertThat(out.out()).as("<<G4 top level prints nothing>>").isEmpty();
    }
}
