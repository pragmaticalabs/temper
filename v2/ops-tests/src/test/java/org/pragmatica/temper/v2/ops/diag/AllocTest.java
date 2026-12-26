package org.pragmatica.temper.v2.ops.diag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// `ops/v2/diag/alloc`, the allocator an operator runs as uid temper through `systemd-run` to see a slice's memory cap kill: it allocates and touches
/// the given bytes and exits 0, and does NOTHING else (no network, no file write). It refuses what is not a decimal count. The kill itself
/// is a HOST check in the rehearsal's C-rows: nothing here runs a cgroup.
///
/// Mutations: no touch (the pages are mapped, never resident); a touch of fewer pages; an argument that is not a decimal accepted; a zero or a
/// 14-digit count accepted; an import of socket / subprocess; a file opened.
class AllocTest {
    static final Path ALLOC = Path.of("..", "..", "ops", "v2", "diag", "alloc").toAbsolutePath().normalize();
    static final Path RSS = Path.of("src", "test", "resources", "diag", "alloc_rss.py").toAbsolutePath();
    static final long MIB = 1024 * 1024;

    private record Run(int rc, long rssKib, int out, int err) {}

    private record Result(String out, String err) {}

    private static Result launch(List<String> command) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));

        builder.environment().put("PATH", "/usr/bin:/bin");
        var process = HermeticProcess.start(builder);
        var out = new String(process.getInputStream().readAllBytes());
        var err = new String(process.getErrorStream().readAllBytes());

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("<<finished>> %s", command).isTrue();
        return new Result(out, err);
    }

    private static Run run(String... args) throws IOException, InterruptedException {
        var command = new java.util.ArrayList<>(List.of("python3", "-I", RSS.toString(), "main", ALLOC.toString()));

        command.addAll(List.of(args));

        var result = launch(command);
        var m = Pattern.compile("rc=(-?\\d+) rss_kib=(\\d+) out=(\\d+) err=(\\d+)\n").matcher(result.out());

        assertThat(m.matches()).as(result.out() + result.err()).isTrue();

        return new Run(Integer.parseInt(m.group(1)), Long.parseLong(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)));
    }

    @Test
    void theScriptIsInTheRepo_andIsExecutable() {
        assertThat(ALLOC).isRegularFile();
        assertThat(ALLOC.toFile().canExecute()).as("mode 0755 (git: 100755)").isTrue();
    }

    /// Allocates and touches exactly the bytes, measured as the ANONYMOUS resident set (`RssAnon`: it counts only the touched mapping's pages, never
    /// file pages, so it does not vary with the page cache the way a peak resident set does: the first form of this test used ru_maxrss and its band
    /// was missed by 2 MiB on a host, which is the mechanism, so it was replaced, not widened). The script's own `main` runs, `touch` wrapped to read
    /// the set while the mapping lives: the growth is the 96 MiB plus a few KiB of interpreter objects.
    @Test
    void itAllocatesAndTouchesExactlyTheBytes() throws Exception {
        assertThat(anonGrowth(96 * MIB)).as("anonymous resident bytes a 96 MiB run added").isBetween(96 * MIB, 97 * MIB);
    }

    /// The instrument's control: a 1 byte run reads about nothing, so the 96 MiB reading is the allocation and not the interpreter, and a mapping that
    /// is not private anonymous memory (a shared one is shmem: `RssAnon` does not move) reads 0 and fails the test above.
    @Test
    void theMeasureReadsAboutNothing_forAOneByteRun() throws Exception {
        assertThat(anonGrowth(1)).isBetween(0L, MIB);
    }

    private static long anonGrowth(long bytes) throws IOException, InterruptedException {
        var result = launch(List.of("python3", "-I", RSS.toString(), "anon", ALLOC.toString(), Long.toString(bytes)));
        var m = Pattern.compile("rc=(-?\\d+) anon_before_kib=(\\d+) anon_during_kib=(\\d+)\n").matcher(result.out());

        assertThat(m.matches()).as(result.out() + result.err()).isTrue();
        assertThat(m.group(1)).isEqualTo("0");

        return (Long.parseLong(m.group(3)) - Long.parseLong(m.group(2))) * 1024;
    }

    /// Exits 0 and says nothing, as the installed file runs it.
    @Test
    void itExitsZero_andSaysNothing() throws Exception {
        var result = run(Long.toString(8 * MIB));

        assertThat(result.rc()).isZero();
        assertThat(result.out() + result.err()).as("nothing printed").isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "+5", "1_0", "01", "x", "1e3", "", " 5", "5 ", "12345678901234", "٤"})
    void anArgumentThatIsNotADecimalCountOfAtMostThirteenDigits_isRefused64_andAllocatesNothing(String arg) throws Exception {
        var run = run(arg);

        assertThat(run.rc()).as(arg).isEqualTo(64);
        assertThat(run.rssKib()).as("nothing was allocated (an interpreter alone peaks far below this)").isLessThan(48 * 1024);
    }

    /// A mapping the kernel refuses is a failure (exit 70), never a pass: under a 512 MiB address-space limit a 4 GiB count cannot be mapped (the control:
    /// 8 MiB under the same limit exits 0, so the limit is the cause).
    @Test
    void aMappingTheKernelRefuses_exits70_notZero() throws Exception {
        var command = new java.util.ArrayList<>(List.of("python3", "-I", RSS.toString(), "limited", Long.toString(512 * MIB), ALLOC.toString()));
        var control = launch(java.util.stream.Stream.concat(command.stream(), java.util.stream.Stream.of(Long.toString(8 * MIB))).toList());
        var refused = launch(java.util.stream.Stream.concat(command.stream(), java.util.stream.Stream.of(Long.toString(4096 * MIB))).toList());

        assertThat(control.out()).as(control.err()).startsWith("rc=0 ");
        assertThat(refused.out()).as(refused.err()).startsWith("rc=70 ").contains(" out=0 ");
    }

    @Test
    void theWrongNumberOfArguments_isRefused64() throws Exception {
        assertThat(run().rc()).isEqualTo(64);
        assertThat(run("1", "2").rc()).isEqualTo(64);
    }

    /// Nothing else: a standard-library-only script of two imports, with no process, no socket, no file opened or written.
    @Test
    void theSourceDoesNothingElse_noNetworkNoFileWrite() throws Exception {
        var source = Files.readAllLines(ALLOC).stream().filter(l -> !l.stripLeading().startsWith("#")).toList();
        var text = String.join("\n", source);

        assertThat(source.stream().filter(l -> l.matches("^(import|from) .*")).toList()).containsExactly("import mmap", "import re", "import sys");
        assertThat(text).doesNotContain("socket", "subprocess", "open(", "os.", "write(", "urllib", "ctypes", "exec(", "eval(", "__import__");
        assertThat(Files.readAllLines(ALLOC).getFirst()).isEqualTo("#!/usr/bin/python3 -IS");
    }
}
