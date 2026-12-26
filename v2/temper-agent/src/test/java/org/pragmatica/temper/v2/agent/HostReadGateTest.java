package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
                                                         + "|\\bnew\\s+Date\\s*\\(\\s*\\)"
                                                         + "|\\bSystem\\s*::\\s*(currentTimeMillis|nanoTime)\\b"
                                                         + "|\\b(Instant|LocalDateTime|LocalDate|LocalTime|ZonedDateTime|OffsetDateTime|UtcInstant)\\s*::\\s*now\\b"
                                                         + "|\\bClock\\s*::\\s*(system|tick)\\w*\\b"
                                                         + "|\\bDate\\s*::\\s*new\\b");
    /// Parsing text by hand: splitting, slicing, searching, number parsing, patterns, readers. Outside `HostText` and `Grammar`
    /// none of it may appear in agent main code (C-S2-PARSE: the grammar parser is the one reader of host text).
    private static final Pattern PARSE = Pattern.compile("\\.\\s*(split|lines|indexOf|lastIndexOf|substring|matches|replaceAll|replaceFirst|readLine)\\s*\\("
                                                         + "|\\bparse(Long|Int|Double|Float|UnsignedLong)\\s*\\("
                                                         + "|\\bNumber\\s*\\.\\s*parse"
                                                         + "|\\bPattern\\s*\\.\\s*compile"
                                                         + "|\\bnew\\s+(Scanner|StringTokenizer|BufferedReader|StringReader)\\b");
    /// The text methods a hand parse of host text uses beyond `PARSE` (C-V226-R1 item 5: the gate was green over `line.replace(" HEAD", "")`
    /// and `detail.contains("prerequisite")`). A name alone cannot say which string is host text, so the pattern guards the files that
    /// read a command's text: the source bundle code, where no host text may be touched by a string method at all.
    private static final Pattern TEXT = Pattern.compile("\\.\\s*(replace|replaceAll|replaceFirst|contains|strip|stripLeading|stripTrailing|trim|isBlank|startsWith|endsWith|charAt)\\s*\\(");
    private static final List<String> TEXT_READERS = List.of("SourceWorkspace.java", "HttpSourceFetch.java");
    /// A command's text is handed to the grammar (`HostText.table`) as it is: a call on `output()` in the same expression is a hand parse.
    private static final Pattern OUTPUT_CALL = Pattern.compile("\\.\\s*output\\s*\\(\\s*\\)\\s*\\.\\s*\\w+");
    /// Hand parses of a command's text that were in main code before the gate saw them (`Commands` trims, `EntryPoints` searches the cron
    /// refusal): named here so that they stay visible and no other file joins them; the drift guard's owner removes them.
    private static final List<String> OUTPUT_CALL_RESIDUE = List.of("Commands.java", "EntryPoints.java");
    /// Reaching for the host's text without `HostFiles`: a raw file read (`Files.read*`, `Files.lines`, `Files.newBufferedReader`,
    /// `Files.newInputStream`, a file reader or stream, a readable channel, a URL's stream or connection, a stream's `readAllBytes`), a raw process read (`ProcessBuilder`, `Runtime
    /// exec`, a process's output stream or reader), or a host path computed from the `HostPath` table (the string a caller would
    /// hand to a read). Host text arrives only via `HostFiles`, so only the `seam` package and the adapter that implements it may.
    /// A reader of JSON text (`JsonMapper`, `ProtocolJson.readString`) is not a host read and is not flagged.
    private static final Pattern ACCESS = Pattern.compile("\\bFiles\\s*\\.\\s*(read\\w*|lines|newBufferedReader|newInputStream|newByteChannel)\\s*\\("
                                                          + "|\\bFiles\\s*::\\s*(read\\w*|lines|newBufferedReader|newInputStream|newByteChannel)\\b"
                                                          + "|\\.\\s*(readAllBytes|readAllLines|newBufferedReader)\\s*\\("
                                                          + "|\\bimport\\s+static\\s+java\\.nio\\.(file\\.Files|channels\\.FileChannel)\\b"
                                                          // a channel is a read unless it is opened to write and not to read
                                                          + "|\\b(Asynchronous)?FileChannel\\s*\\.\\s*open\\s*\\((?![^;]*\\bWRITE\\b)"
                                                          + "|\\b(Asynchronous)?FileChannel\\s*\\.\\s*open\\s*\\([^;]*\\bREAD\\b"
                                                          + "|\\bnew\\s+(\\w+\\s*\\.\\s*)*(FileReader|FileInputStream|RandomAccessFile|ProcessBuilder)\\b"
                                                          + "|\\bRuntime\\s*\\.\\s*getRuntime\\s*\\(\\s*\\)\\s*\\.\\s*exec\\b"
                                                          + "|\\.\\s*(openStream|openConnection|getInputStream|getErrorStream|inputReader|errorReader)\\s*\\("
                                                          + "|\\bHostPath\\s*\\.\\s*\\w+\\s*\\.\\s*(path|in)\\s*\\(");
    /// A value of the type `HostFiles`, by the name its declaration gives it: it is passed to `HostText.read` and `HostText.find`
    /// and never asked for text (`<name>.read(` or `<name>.find(`), which is how the grammar is bypassed.
    private static final Pattern HANDLE = Pattern.compile("\\bHostFiles\\s+(\\w+)");
    /// `HostText.number` reads a token, never a file: a class that holds a `HostFiles` reads files through `HostText.read`.
    private static final Pattern TOKEN = Pattern.compile("\\bHostText\\s*\\.\\s*number\\b");
    private static final Pattern FILES = Pattern.compile("\\bHostFiles\\b");
    private static final List<String> PARSER_HOMES = List.of("HostText.java", "Grammar.java", "UnitProperties.java", "MavenLog.java");
    private static final Path MAIN = Path.of("src/main/java");
    private static final Path TEST = Path.of("src/test/java");
    /// The clock seam, by its fully-qualified class: a file called `HostClock.java` in any other package is not the seam.
    private static final List<String> CLOCK_HOMES = List.of("org.pragmatica.temper.v2.agent.adapter.HostClock");
    private static final List<String> LITERAL_HOMES = List.of("HostPath.java", "HostReadGateTest.java", "HostPathTableTest.java");

    private static List<Path> sources(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(path -> path.toString().endsWith(".java")).toList();
        }
    }

    /// The pattern runs over the whole text, so a call split over lines (`Files` on one, `.readString(` on the next) is still a hit.
    private static List<String> linesMatching(Pattern pattern, String text, Path file) {
        return pattern.matcher(text)
                      .results()
                      .map(match -> file + ":" + (1 + text.substring(0, match.start()).chars().filter(c -> c == '\n').count()))
                      .distinct()
                      .toList();
    }

    private static List<String> hits(Pattern pattern, List<Path> files, List<String> exempt) throws IOException {
        var found = new ArrayList<String>();

        for (var file : files) {
            if (exempt.contains(file.getFileName().toString())) {
                continue;
            }
            found.addAll(linesMatching(pattern, Files.readString(file), file));
        }
        return found;
    }

    /// R-DRIFT-1: a whole-file read sized by the file's reported size returns the first byte of a /proc/sys file (size 0, end-of-file at
    /// any offset after 0). The agent reads a whole file in ONE place, `HostAdapters`' streaming reader: no JDK whole-file helper anywhere,
    /// and one file open for reading.
    private static final Pattern SIZED_READ = Pattern.compile("\\bFiles\\s*\\.\\s*(readString|readAllBytes|readAllLines|lines|newBufferedReader)\\s*\\(");
    private static final Pattern FILE_OPEN = Pattern.compile("\\bFiles\\s*\\.\\s*newInputStream\\s*\\(");

    @Test
    void theAgentReadsAWholeFileOnlyThroughTheOneStreamingReader() throws IOException {
        assertThat(hits(SIZED_READ, sources(MAIN), List.of())).isEmpty();
        assertThat(hits(FILE_OPEN, sources(MAIN), List.of())).hasSize(1).first().asString().contains("HostAdapters.java");
    }

    @Test
    void theSizedReadPatternMatchesTheJdkWholeFileHelpers() {
        assertThat(SIZED_READ.matcher("() -> Files.readString(file))").find()).isTrue();
        assertThat(SIZED_READ.matcher("Files . readAllBytes(file)").find()).isTrue();
        assertThat(SIZED_READ.matcher("as `Files.readString` made it").find()).isFalse();
        assertThat(FILE_OPEN.matcher("Files.newInputStream(file, options)").find()).isTrue();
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
    void theClockPatternMatchesAClockMethodReferenceAndNothingElse() {
        assertThat(CLOCK.matcher("Supplier<Instant> clock = Instant::now;").find()).isTrue();
        assertThat(CLOCK.matcher("Supplier<Clock> clock = Clock::systemUTC;").find()).isTrue();
        assertThat(CLOCK.matcher("Supplier<UtcInstant> at = UtcInstant::now;").find()).isTrue();
        assertThat(CLOCK.matcher("LongSupplier ticks = System::nanoTime;").find()).isTrue();
        assertThat(CLOCK.matcher("LongSupplier millis = System :: currentTimeMillis;").find()).isTrue();
        assertThat(CLOCK.matcher("Supplier<Date> at = Date::new;").find()).isTrue();
        assertThat(CLOCK.matcher("Function<String, Instant> parse = Instant::parse;").find()).isFalse();
        assertThat(CLOCK.matcher("Supplier<Clock> fixed = this::clock;").find()).isFalse();
    }

    private static String qualified(Path dir, Path file) {
        return dir.relativize(file).toString().replaceAll("\\.java$", "").replace('/', '.');
    }

    private static List<String> clockHits(Path dir) throws IOException {
        return hits(CLOCK, sources(dir).stream().filter(file -> !CLOCK_HOMES.contains(qualified(dir, file))).toList(), List.of());
    }

    @Test
    void noClockReadInAgentMainCodeOutsideTheClockSeam() throws IOException {
        assertThat(clockHits(MAIN)).isEmpty();
    }

    @Test
    void theClockSeamIsExemptByItsQualifiedClassAndNoOtherFileOfThatNameIs(@TempDir Path root) throws IOException {
        var seam = Files.createDirectories(root.resolve("org/pragmatica/temper/v2/agent/adapter"));
        var other = Files.createDirectories(root.resolve("org/elsewhere"));

        Files.writeString(seam.resolve("HostClock.java"), "class HostClock { Object now() { return Clock.systemUTC(); } }\n");
        assertThat(clockHits(root)).isEmpty();
        Files.writeString(other.resolve("HostClock.java"), "class HostClock { Object now() { return Clock.systemUTC(); } }\n");
        assertThat(clockHits(root)).hasSize(1).first().asString().contains("elsewhere").endsWith("HostClock.java:1");
    }

    @Test
    void aClockMethodReferenceOutsideTheSeamIsRedAndTheGateNamesTheLine(@TempDir Path root) throws IOException {
        var bodies = List.of("Instant::now", "Clock::systemUTC", "UtcInstant::now", "System::nanoTime");

        for (var index = 0; index < bodies.size(); index++) {
            guardClass(root, "Ref" + index, "((Supplier<Object>) " + bodies.get(index) + ")");
        }
        assertThat(clockHits(root)).hasSize(bodies.size());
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

    /// The `manifest` package reads Java classes, POMs and plugin versions (the port of v1's manifest rules), not host text: the
    /// grammar parser is the reader of what the kernel and systemd write, and does not apply to it.
    private static List<Path> outsideTheManifest(List<Path> files) {
        return files.stream().filter(file -> !file.toString().contains("/manifest/")).toList();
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
    void theTextPatternMatchesAStringMethodOfAHandParseAndNothingElse() {
        assertThat(TEXT.matcher("Result.success(line.replace(\" HEAD\", \"\"))").find()).isTrue();
        assertThat(TEXT.matcher("detail.contains(\"prerequisite\")").find()).isTrue();
        assertThat(TEXT.matcher("found.strip().equals(headSha)").find()).isTrue();
        assertThat(TEXT.matcher("status.isBlank()").find()).isTrue();
        assertThat(TEXT.matcher("text . trim ( )").find()).isTrue();
        assertThat(TEXT.matcher("found.equals(headSha)").find()).isFalse();
        assertThat(TEXT.matcher("var files = List.of(a, b)").find()).isFalse();
        assertThat(OUTPUT_CALL.matcher("refusal.apply(output.output().strip())").find()).isTrue();
        assertThat(OUTPUT_CALL.matcher("HostText.table(grammar, output.output())").find()).isFalse();
    }

    @Test
    void noHostTextOfTheSourceBundleCodeIsTouchedByAStringMethod() throws IOException {
        var readers = sources(MAIN).stream().filter(file -> TEXT_READERS.contains(file.getFileName().toString())).toList();

        assertThat(readers).as("the gate sees the source bundle readers").hasSize(TEXT_READERS.size());
        assertThat(hits(TEXT, readers, PARSER_HOMES)).isEmpty();
    }

    @Test
    void noCommandOutputTextIsCalledOnByHandOutsideTheGrammar() throws IOException {
        assertThat(hits(OUTPUT_CALL, outsideTheSeam(sources(MAIN)), OUTPUT_CALL_RESIDUE)).isEmpty();
    }

    @Test
    void theAccessPatternMatchesAJdkReadOrAComputedHostPathAndNothingElse() {
        assertThat(ACCESS.matcher("Files.readString(file)").find()).isTrue();
        assertThat(ACCESS.matcher("new String(in.readAllBytes())").find()).isTrue();
        assertThat(ACCESS.matcher("Files.readAllLines(file)").find()).isTrue();
        assertThat(ACCESS.matcher("HostPath.MEMINFO.path()").find()).isTrue();
        assertThat(ACCESS.matcher("HostPath.CGROUP_MEMORY_MAX.in(cgroup)").find()).isTrue();
        assertThat(ACCESS.matcher("org.pragmatica.temper.v2.agent.seam.HostPath.MEMINFO.path()").find()).isTrue();
        assertThat(ACCESS.matcher("Files.lines(file)").find()).isTrue();
        assertThat(ACCESS.matcher("Files . newBufferedReader(file)").find()).isTrue();
        assertThat(ACCESS.matcher("Files.readString(Path.of(\"/proc/meminfo\"))").find()).isTrue();
        assertThat(ACCESS.matcher("var process = new ProcessBuilder(\"df\").start();").find()).isTrue();
        assertThat(ACCESS.matcher("Runtime.getRuntime().exec(\"df\")").find()).isTrue();
        assertThat(ACCESS.matcher("new String(process.getInputStream().readAllBytes())").find()).isTrue();
        assertThat(ACCESS.matcher("process.inputReader()").find()).isTrue();
        assertThat(ACCESS.matcher("new FileInputStream(file)").find()).isTrue();
        assertThat(ACCESS.matcher("new java.io.FileInputStream(file)").find()).isTrue();
        assertThat(ACCESS.matcher("new java.lang.ProcessBuilder(\"df\")").find()).isTrue();
        assertThat(ACCESS.matcher("ProtocolJson.readString(ticket)").find()).isFalse();
        assertThat(ACCESS.matcher("var ticket = JsonMapper.builder().build().readValue(text, Ticket.class);").find()).isFalse();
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
        assertThat(hits(PARSE, outsideTheManifest(sources(MAIN)), PARSER_HOMES)).isEmpty();
    }

    /// A read of a resource packed in the agent's own jar (through a class or a class loader) is classpath, not host, wherever it is
    /// written: that span is blanked (newlines kept, so line numbers hold) before the access pattern runs. Only the call chained onto the
    /// lookup is recognized; a stream held in a variable and read later is a hit. The resource name holds no parenthesis and no newline,
    /// so no call (and no comment spanning lines) can sit inside the blanked span. Every other read in a non-seam file is a hit, whatever
    /// the file is called; only `HostAdapters` (the seam's adapter) is exempt as a file, and no call site is.
    private static final Pattern CLASSPATH_READ = Pattern.compile("(\\.\\s*class|\\b(getClass|getClassLoader|getContextClassLoader)\\s*\\(\\s*\\))\\s*"
                                                                  + "(\\.\\s*getClassLoader\\s*\\(\\s*\\)\\s*)?"
                                                                  + "\\.\\s*(getResourceAsStream\\s*\\([^()\\n]*\\)\\s*\\.\\s*readAllBytes\\s*\\(\\s*\\)"
                                                                  + "|getResource\\s*\\([^()\\n]*\\)\\s*\\.\\s*(openStream\\s*\\(\\s*\\)(\\s*\\.\\s*readAllBytes\\s*\\(\\s*\\))?"
                                                                  + "|openConnection\\s*\\(\\s*\\)(\\s*\\.\\s*getInputStream\\s*\\(\\s*\\))?))");

    private static String blankedClasspathReads(String text) {
        return CLASSPATH_READ.matcher(text).replaceAll(found -> found.group().replaceAll("[^\\n]", " "));
    }

    private static List<String> accessHitsIn(Path file) throws IOException {
        return linesMatching(ACCESS, blankedClasspathReads(Files.readString(file)), file);
    }

    private static List<String> accessHits(Path dir) throws IOException {
        var found = new ArrayList<String>();

        for (var file : outsideTheSeam(sources(dir))) {
            if (!file.getFileName().toString().equals("HostAdapters.java")) {
                found.addAll(accessHitsIn(file));
            }
        }
        return found;
    }

    @Test
    void noHostFileIsReachedOutsideTheSeamAndTheAdapterThatImplementsIt() throws IOException {
        assertThat(accessHits(MAIN)).isEmpty();
    }

    private static Path guardClass(Path root, String name, String body) throws IOException {
        var dir = Files.createDirectories(root.resolve("guard"));

        Files.writeString(dir.resolve(name + ".java"), "class " + name + " { Object read() { return " + body + "; } }\n");
        return root;
    }

    @Test
    void aRawFileReadOfAHostFileInAGuardClassIsRedAndTheGateNamesTheLine(@TempDir Path root) throws IOException {
        guardClass(root, "RawRead", "Files.readString(Path.of(\"/proc/meminfo\"))");

        assertThat(accessHits(root)).hasSize(1).first().asString().endsWith("RawRead.java:1");
    }

    @Test
    void aRawFileOrProcessReadInAGuardClassIsRedWhicheverCallItUses(@TempDir Path root) throws IOException {
        var bodies = List.of("Files.lines(file)",
                             "Files.readAllLines(file)",
                             "Files.newBufferedReader(file)",
                             "new ProcessBuilder(\"df\").start()",
                             "process.getInputStream()",
                             "new java.io.FileInputStream(\"x\")");

        for (var index = 0; index < bodies.size(); index++) {
            guardClass(root, "Raw" + index, bodies.get(index));
        }
        assertThat(accessHits(root)).hasSize(bodies.size());
    }

    @Test
    void aProtocolJsonReadOfATicketStringInAGuardClassIsGreen(@TempDir Path root) throws IOException {
        guardClass(root, "TicketRead", "ProtocolJson.readString(ticket)");
        guardClass(root, "ValueRead", "JsonMapper.builder().build().readValue(text, Ticket.class)");

        assertThat(accessHits(root)).isEmpty();
    }

    private static final String RESOURCE_READ = "new String(DockerRoot.class.getResourceAsStream(\"docker-root\")\n.readAllBytes(), UTF_8)";

    private static void source(Path root, String name, String... lines) throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("adapter")).resolve(name + ".java"),
                          "class " + name + " {\n" + String.join("\n", lines) + "\n}\n");
    }

    @Test
    void aClasspathResourceReadAloneIsNotAHostRead(@TempDir Path root) throws IOException {
        source(root, "DockerRoot", "Object a() { return " + RESOURCE_READ + "; }");

        assertThat(accessHits(root)).isEmpty();
    }

    @Test
    void aHostFileReadBesideAClasspathResourceReadIsRedWhateverTheFileIsCalled(@TempDir Path root) throws IOException {
        source(root, "DockerRoot",
               "Object a() { return " + RESOURCE_READ + "; }",
               "Object b() { return Files.readAllLines(Path.of(\"/etc/passwd\")); }");

        assertThat(accessHits(root)).hasSize(1).first().asString().endsWith("DockerRoot.java:4");
    }

    @Test
    void aReadOnTheSameLineAsAClasspathResourceReadIsStillRed(@TempDir Path root) throws IOException {
        source(root, "DockerRoot", "Object a() { return " + RESOURCE_READ + " + Files.readString(Path.of(\"/etc/passwd\")); }");

        assertThat(accessHits(root)).hasSize(1);
    }

    @Test
    void aReadBeforeAOneLineClasspathResourceReadOnTheSameLineIsStillRed(@TempDir Path root) throws IOException {
        source(root, "DockerRoot",
               "Object a() { return Files.readString(Path.of(\"/etc/passwd\")) + new String(X.class.getResourceAsStream(\"docker-root\").readAllBytes()); }");

        assertThat(accessHits(root)).hasSize(1);
    }

    @Test
    void aCommentInsideTheResourceCallHidesNoHostRead(@TempDir Path root) throws IOException {
        source(root, "DockerRoot",
               "Object a() { return // X.class.getResourceAsStream(",
               " Files.readAllBytes(Path.of(\"/etc/passwd\"",
               " // ).readAllBytes()",
               " )); }",
               "Object b() { return X.class.getResourceAsStream(/* */ Files.readAllBytes(Path.of(\"/etc/passwd\")) /* */).readAllBytes(); }");

        // the passwd reads (lines 4 and 6) are hits; the unblanked resource call in the comment (line 3) is a hit too, never a cover
        assertThat(accessHits(root)).anyMatch(hit -> hit.endsWith("DockerRoot.java:4")).anyMatch(hit -> hit.endsWith("DockerRoot.java:6"));
    }

    @Test
    void noCallSiteIsExemptSoTheOldReportCounterOpenIsRed(@TempDir Path root) throws IOException {
        source(root, "ReportCounter",
               "Object a() { return Files.newInputStream(report, LinkOption.NOFOLLOW_LINKS); }",
               "Object b() { var report = Path.of(\"/etc/passwd\"); return Files.newInputStream(report, LinkOption.NOFOLLOW_LINKS); }");

        assertThat(accessHits(root)).hasSize(2);
    }

    @Test
    void theSeamAndTheHostAdaptersMayReadRawFiles(@TempDir Path root) throws IOException {
        var seam = Files.createDirectories(root.resolve("seam"));

        Files.writeString(seam.resolve("Raw.java"), "class Raw { Object r() { return Files.readString(file); } }\n");
        Files.writeString(root.resolve("HostAdapters.java"), "class HostAdapters { Object r() { return Files.lines(file); } }\n");
        assertThat(accessHits(root)).isEmpty();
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

    @Test
    void everyFormOfAHostReadIsRed(@TempDir Path root) throws IOException {
        var bodies = List.of("URI.create(\"file:///etc/passwd\").toURL().openStream()",
                             "new URL(\"file:///etc/passwd\").openStream()",
                             "url.openConnection().getContent()",
                             "FileChannel.open(file)",
                             "FileChannel.open(file, StandardOpenOption.READ)",
                             "FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)",
                             "AsynchronousFileChannel.open(file)",
                             "new RandomAccessFile(\"x\", \"r\")",
                             "Files.newByteChannel(file)",
                             "Files\n    .readString(file)",
                             "Files.\n    newInputStream(file)",
                             "map(Files::readString)");

        for (var index = 0; index < bodies.size(); index++) {
            guardClass(root, "Form" + index, bodies.get(index));
        }
        source(root, "StaticImport", "import static java.nio.file.Files.readString;");

        assertThat(accessHits(root)).hasSize(bodies.size() + 1);
    }

    @Test
    void aChannelOpenedOnlyToWriteIsNotARead(@TempDir Path root) throws IOException {
        guardClass(root, "WriteOnly", "FileChannel.open(temp,\n StandardOpenOption.CREATE,\n StandardOpenOption.WRITE)");

        assertThat(accessHits(root)).isEmpty();
    }

    @Test
    void aClasspathResourceReadIsGreenInAnyClassAndByAnyLookup(@TempDir Path root) throws IOException {
        var bodies = List.of("getClass().getResourceAsStream(\"a\").readAllBytes()",
                             "getClass().getClassLoader().getResourceAsStream(\"a\").readAllBytes()",
                             "Thread.currentThread().getContextClassLoader().getResourceAsStream(\"a\").readAllBytes()",
                             "Anything.class.getResource(\"a\").openStream().readAllBytes()",
                             "Anything.class.getResource(\"a\").openConnection().getInputStream()");

        for (var index = 0; index < bodies.size(); index++) {
            guardClass(root, "Resource" + index, bodies.get(index));
        }

        assertThat(accessHits(root)).isEmpty();
    }
}
