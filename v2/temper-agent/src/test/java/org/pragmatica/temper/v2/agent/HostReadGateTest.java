package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The grep gate of C-S2-HOSTREAD (M2 and H1) over the agent module's own sources: no file-existence probe in main code (a
/// probe answers `false` for "cannot see", which then reads as "absent"; `HostFiles` is the one three-way read), and no
/// `/proc` or `/sys` literal outside the `HostPath` table, in main or test code. Item 8 (L8) is decided here, not built: WP1
/// has no consumer of time, so it carries no clock seam (nothing speculative); a clock read in main code fails this gate
/// until the first work package that needs time adds the seam (a `HostClock`, the one place allowed to read the system clock).
class HostReadGateTest {
    private static final Pattern PROBE = Pattern.compile("\\bFiles\\s*\\.\\s*(exists|notExists|isReadable|isRegularFile|isDirectory|isSymbolicLink)\\b"
                                                         + "|\\bimport\\s+static\\s+java\\.nio\\.file\\.Files\\b"
                                                         + "|\\.(canRead|exists|isFile|isDirectory)\\s*\\(\\s*\\)");
    private static final Pattern HOST_LITERAL = Pattern.compile("\"/(proc|sys)[/\"]");
    private static final Pattern CLOCK = Pattern.compile("\\bSystem\\s*\\.\\s*(currentTimeMillis|nanoTime)\\b"
                                                         + "|\\b(Instant|LocalDateTime|LocalDate|LocalTime|ZonedDateTime|OffsetDateTime|UtcInstant)\\s*\\.\\s*now\\b"
                                                         + "|\\bClock\\s*\\.\\s*(system|tick)\\w*\\b"
                                                         + "|\\bnew\\s+Date\\s*\\(\\s*\\)");
    /// Parsing text by hand: splitting, slicing, searching, number parsing, patterns, readers. Outside `HostText` and `Grammar`
    /// none of it may appear in agent main code (C-S2-PARSE: the grammar parser is the one reader of host text).
    private static final Pattern PARSE = Pattern.compile("\\.\\s*(split|lines|indexOf|lastIndexOf|substring|matches|replaceAll|replaceFirst|readLine)\\s*\\("
                                                         + "|\\bparse(Long|Int|Double|Float|UnsignedLong)\\s*\\("
                                                         + "|\\bNumber\\s*\\.\\s*parse"
                                                         + "|\\bPattern\\s*\\.\\s*compile"
                                                         + "|\\bnew\\s+(Scanner|StringTokenizer|BufferedReader|StringReader)\\b");
    /// Reaching for the host's text without the grammar: a JDK file or stream read, or a host path computed from the `HostPath`
    /// table (the string a caller would hand to a read). Only the `seam` package and the adapter that implements `HostFiles`
    /// may.
    private static final Pattern ACCESS = Pattern.compile("\\.\\s*(readString|readAllLines|readAllBytes|newBufferedReader)\\s*\\("
                                                          + "|\\bHostPath\\s*\\.\\s*\\w+\\s*\\.\\s*(path|in)\\s*\\(");
    /// A value of the type `HostFiles`, by the name its declaration gives it: it is passed to `HostText.read` and `HostText.find`
    /// and never asked for text (`<name>.read(` or `<name>.find(`), which is how the grammar is bypassed.
    private static final Pattern HANDLE = Pattern.compile("\\bHostFiles\\s+(\\w+)");
    /// `HostText.number` reads a token, never a file: a class that holds a `HostFiles` reads files through `HostText.read`.
    private static final Pattern TOKEN = Pattern.compile("\\bHostText\\s*\\.\\s*number\\b");
    private static final Pattern FILES = Pattern.compile("\\bHostFiles\\b");
    private static final List<String> PARSER_HOMES = List.of("HostText.java", "Grammar.java");
    private static final Path MAIN = Path.of("src/main/java");
    private static final Path TEST = Path.of("src/test/java");
    private static final List<String> CLOCK_HOMES = List.of("HostClock.java");
    private static final List<String> LITERAL_HOMES = List.of("HostPath.java", "HostReadGateTest.java", "HostPathTableTest.java");

    private static List<Path> sources(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(path -> path.toString().endsWith(".java")).toList();
        }
    }

    private static List<String> hits(Pattern pattern, List<Path> files, List<String> exempt) throws IOException {
        var found = new ArrayList<String>();

        for (var file : files) {
            if (exempt.contains(file.getFileName().toString())) {
                continue;
            }
            var lines = Files.readAllLines(file);
            for (var i = 0; i < lines.size(); i++) {
                if (pattern.matcher(lines.get(i)).find()) {
                    found.add(file + ":" + (i + 1));
                }
            }
        }
        return found;
    }

    @Test
    void theGateSeesTheSourcesItGuards() throws IOException {
        assertThat(sources(MAIN)).hasSizeGreaterThanOrEqualTo(19);
        assertThat(sources(TEST)).hasSizeGreaterThanOrEqualTo(10);
    }

    @Test
    void theProbePatternMatchesAProbeAndNothingElse() {
        assertThat(PROBE.matcher("return Files.exists(file)").find()).isTrue();
        assertThat(PROBE.matcher("Files . notExists(file)").find()).isTrue();
        assertThat(PROBE.matcher("Files.isReadable(file)").find()).isTrue();
        assertThat(PROBE.matcher("file.toFile().canRead()").find()).isTrue();
        assertThat(PROBE.matcher("import static java.nio.file.Files.exists;").find()).isTrue();
        assertThat(PROBE.matcher("Files.readString(file)").find()).isFalse();
    }

    @Test
    void theLiteralPatternMatchesAHostPathAndNothingElse() {
        assertThat(HOST_LITERAL.matcher(".file(\"/proc/meminfo\", text)").find()).isTrue();
        assertThat(HOST_LITERAL.matcher("ROOT = \"/sys/fs/cgroup/\"").find()).isTrue();
        assertThat(HOST_LITERAL.matcher("\"/work\"").find()).isFalse();
    }

    @Test
    void theClockPatternMatchesAClockReadAndNothingElse() {
        assertThat(CLOCK.matcher("var at = System.currentTimeMillis();").find()).isTrue();
        assertThat(CLOCK.matcher("long t = System . nanoTime();").find()).isTrue();
        assertThat(CLOCK.matcher("return Instant.now();").find()).isTrue();
        assertThat(CLOCK.matcher("UtcInstant.now()").find()).isTrue();
        assertThat(CLOCK.matcher("Clock.systemUTC()").find()).isTrue();
        assertThat(CLOCK.matcher("new Date()").find()).isTrue();
        assertThat(CLOCK.matcher("Instant.parse(text)").find()).isFalse();
        assertThat(CLOCK.matcher("var nowhere = 1; known(now)").find()).isFalse();
    }

    @Test
    void noClockReadInAgentMainCodeOutsideTheClockSeam() throws IOException {
        assertThat(hits(CLOCK, sources(MAIN), CLOCK_HOMES)).isEmpty();
    }

    @Test
    void noFileExistenceProbeInAgentMainCode() throws IOException {
        assertThat(hits(PROBE, sources(MAIN), List.of())).isEmpty();
    }

    @Test
    void noHostPathLiteralOutsideTheTableInMainCode() throws IOException {
        assertThat(hits(HOST_LITERAL, sources(MAIN), LITERAL_HOMES)).isEmpty();
    }

    @Test
    void noHostPathLiteralOutsideTheTableInTestFixtures() throws IOException {
        assertThat(hits(HOST_LITERAL, sources(TEST), LITERAL_HOMES)).isEmpty();
    }

    private static List<Path> outsideTheSeam(List<Path> files) {
        return files.stream().filter(file -> !file.toString().contains("/seam/")).toList();
    }

    @Test
    void theParsePatternMatchesHandParsingAndNothingElse() {
        assertThat(PARSE.matcher("var parts = line.trim().split(\"\\\\s+\");").find()).isTrue();
        assertThat(PARSE.matcher("return text.lines().filter(x)").find()).isTrue();
        assertThat(PARSE.matcher("key.substring(0, 3)").find()).isTrue();
        assertThat(PARSE.matcher("Long.parseLong(token)").find()).isTrue();
        assertThat(PARSE.matcher("return Number.parseLong(text)").find()).isTrue();
        assertThat(PARSE.matcher("var p = Pattern.compile(x)").find()).isTrue();
        assertThat(PARSE.matcher("new Scanner(text)").find()).isTrue();
        assertThat(PARSE.matcher("line.indexOf(':')").find()).isTrue();
        assertThat(PARSE.matcher("return success(table.get(key))").find()).isFalse();
        assertThat(PARSE.matcher("Verify.ensure(value, Verify.Is::between, 1, 2, cause)").find()).isFalse();
    }

    @Test
    void theAccessPatternMatchesAJdkReadOrAComputedHostPathAndNothingElse() {
        assertThat(ACCESS.matcher("Files.readString(file)").find()).isTrue();
        assertThat(ACCESS.matcher("new String(in.readAllBytes())").find()).isTrue();
        assertThat(ACCESS.matcher("Files.readAllLines(file)").find()).isTrue();
        assertThat(ACCESS.matcher("HostPath.MEMINFO.path()").find()).isTrue();
        assertThat(ACCESS.matcher("HostPath.CGROUP_MEMORY_MAX.in(cgroup)").find()).isTrue();
        assertThat(ACCESS.matcher("org.pragmatica.temper.v2.agent.seam.HostPath.MEMINFO.path()").find()).isTrue();
        assertThat(ACCESS.matcher("HostText.read(files, HostPath.MEMINFO)").find()).isFalse();
        assertThat(ACCESS.matcher("HostText.find(files, HostPath.ARC_MAX)").find()).isFalse();
        assertThat(ACCESS.matcher("return ArcGuard.read(files)").find()).isFalse();
    }

    @Test
    void theHandlePatternNamesTheHostFilesValuesOfAFile() {
        var named = HANDLE.matcher("static Result<X> read(HostFiles files, DiskProbe disk) { Cgroups(HostFiles fs)");
        var names = new ArrayList<String>();

        while (named.find()) {
            names.add(named.group(1));
        }
        assertThat(names).containsExactly("files", "fs");
        assertThat(HANDLE.matcher("import org.pragmatica.temper.v2.agent.seam.HostFiles;").find()).isFalse();
    }

    @Test
    void theTokenPatternMatchesTheNumberReadOnly() {
        assertThat(TOKEN.matcher("HostText.number(\"MainPID\", text)").find()).isTrue();
        assertThat(TOKEN.matcher("HostText.read(files, HostPath.MEMINFO)").find()).isFalse();
        assertThat(FILES.matcher("import org.pragmatica.temper.v2.agent.seam.HostFiles;").find()).isTrue();
    }

    @Test
    void noHostTextIsParsedByHandOutsideTheGrammarParser() throws IOException {
        assertThat(hits(PARSE, sources(MAIN), PARSER_HOMES)).isEmpty();
    }

    @Test
    void noHostFileIsReachedOutsideTheSeamAndTheAdapterThatImplementsIt() throws IOException {
        assertThat(hits(ACCESS, outsideTheSeam(sources(MAIN)), List.of("HostAdapters.java"))).isEmpty();
    }

    @Test
    void noHostFilesValueIsAskedForTextOutsideTheSeamAndTheAdapterThatImplementsIt() throws IOException {
        var found = new ArrayList<String>();
        var holders = 0;

        for (var file : outsideTheSeam(sources(MAIN))) {
            if (file.getFileName().toString().equals("HostAdapters.java")) {
                continue;
            }
            var source = Files.readString(file);
            var handles = HANDLE.matcher(source);

            while (handles.find()) {
                holders++;
                var asked = Pattern.compile("\\b" + handles.group(1) + "\\s*\\.\\s*(read|find)\\s*\\(").matcher(source);

                if (asked.find()) {
                    found.add(file + ": " + handles.group(1) + "." + asked.group(1) + "(");
                }
            }
        }
        assertThat(holders).as("the gate sees the HostFiles values it guards").isGreaterThanOrEqualTo(4);
        assertThat(found).isEmpty();
    }

    @Test
    void aClassThatHoldsAHostFilesReadsItsTextOnlyThroughTheGrammar() throws IOException {
        var holders = new ArrayList<Path>();

        for (var file : outsideTheSeam(sources(MAIN))) {
            if (FILES.matcher(Files.readString(file)).find()) {
                holders.add(file);
            }
        }
        assertThat(holders).isNotEmpty();
        assertThat(hits(TOKEN, holders, List.of())).isEmpty();
    }
}
