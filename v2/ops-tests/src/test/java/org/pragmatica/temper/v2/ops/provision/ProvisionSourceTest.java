package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// S2 (fixlist-bb5-r1): what the provisioner installs is exactly the tree of the commit its ledger records, never the working tree of `--src`.
/// Every input below puts a marker into the working tree only (an edit, an untracked file, an untracked link); the run must either refuse with
/// nothing written, or finish with the marker nowhere under the root and the ledger's unsubstituted-rows md5 taken from the commit.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionSourceTest {
    static final String MARK = "WORKTREE-ONLY-MARK-7f3a91";
    static final String BROKER = "ops/v2/tool/broker";
    static final String DATA = "ops/v2/tool/lib/controller-hosts";

    @TempDir
    Path work;

    static Stream<String> workingTreeOnly() {
        return Stream.of("edited broker", "edited lib file", "edited data file", "edited seed-host", "edit staged but not committed", "untracked lib file", "untracked file in the tool directory",
                         "untracked link in lib", "untracked link among the data files");
    }

    private void taint(ProvisionFixture f, String input) throws Exception {
        var outside = work.resolve("outside.txt");

        Files.writeString(outside, MARK + "\n");

        switch (input) {
            case "edited broker" -> append(f, BROKER);
            case "edited lib file" -> append(f, "ops/v2/tool/lib/reader");
            case "edited data file" -> append(f, DATA);
            case "edited seed-host" -> append(f, "ops/v2/provision/seed-host");
            case "edit staged but not committed" -> {
                append(f, BROKER);
                f.srcGit("add", BROKER);
            }
            case "untracked lib file" -> Files.writeString(f.src.resolve("ops/v2/tool/lib/extra"), "#!/bin/sh\n# " + MARK + "\n");
            case "untracked file in the tool directory" -> Files.writeString(f.src.resolve("ops/v2/tool/stray"), MARK + "\n");
            case "untracked link in lib" -> Files.createSymbolicLink(f.src.resolve("ops/v2/tool/lib/linked"), outside);
            case "untracked link among the data files" -> Files.createSymbolicLink(f.src.resolve("ops/v2/tool/lib/linked.txt"), outside);
            default -> throw new IllegalArgumentException(input);
        }
    }

    private static void append(ProvisionFixture f, String relative) throws Exception {
        var p = f.src.resolve(relative);

        Files.writeString(p, Files.readString(p) + "# " + MARK + "\n");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("workingTreeOnly")
    void nothingThatIsOnlyInTheWorkingTreeIsInstalled(String input) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        taint(f, input);

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        if (r.rc() == 3) {
            assertThat(f.snapshot()).as("<<S2 %s root unchanged>>", input).isEqualTo(before);
            assertThat(f.traceText()).as("<<S2 %s no tool called>>", input).isEmpty();

            return;
        }

        assertThat(r.rc()).as("<<S2 %s is a REFUSE or a clean install>> %s", input, r.out()).isZero();
        assertThat(f.filesHolding(MARK)).as("<<S2 %s marker installed>>", input).isEmpty();

        var line1 = Files.readString(f.root.resolve("etc/temper/ledger")).lines().reduce((first, last) -> last).orElseThrow().split(" ");

        assertThat(line1[5]).as("<<S2 %s the ledger names the commit>>", input).isEqualTo(f.tip());
    }

    @Test
    void aSymlinkEntryInTheCommitIsRefusedAndNothingIsWritten() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var outside = work.resolve("outside.txt");

        Files.writeString(outside, MARK + "\n");
        Files.createSymbolicLink(f.src.resolve("ops/v2/tool/lib/linked"), outside);
        f.srcGit("add", ".");
        f.srcGit("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "a link in lib");

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<S2 committed link rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<S2 committed link root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<S2 committed link no tool called>>").isEmpty();
    }

    @Test
    void aCleanCheckoutInstallsExactlyTheCommittedTree() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH S2 clean rc>> %s", r.out()).isZero();

        for (var lib : f.srcGit("ls-tree", "--name-only", "HEAD:ops/v2/tool/lib/").out().split("\\s+")) {
            assertThat(Files.readString(f.root.resolve("usr/local/lib/temper-v2/tool/lib/" + lib))).as("<<S2 lib %s is the commit's>>", lib).isEqualTo(f.srcGit("show", "HEAD:ops/v2/tool/lib/" + lib).out());
        }

        assertThat(f.filesHolding(f.srcGit("show", "HEAD:" + BROKER).out())).as("<<S2 the broker is the commit's>>").isNotEmpty();
        try (var installed = Files.walk(f.root.resolve("usr/local/lib/temper-v2"))) {
            var have = installed.filter(Files::isRegularFile).map(p -> f.root.resolve("usr/local/lib/temper-v2").relativize(p).toString()).filter(p -> !p.startsWith("terms/")).sorted().toList();
            var want = f.srcGit("ls-tree", "-r", "--name-only", "HEAD:ops/v2").out().lines().sorted().toList();

            assertThat(have).as("<<S2 exactly the commit's ops/v2 tree, no file beyond it but LIB/terms, the temper-terms tree (C-V2-LAYOUT)>>").isEqualTo(want);
        }
    }
}
