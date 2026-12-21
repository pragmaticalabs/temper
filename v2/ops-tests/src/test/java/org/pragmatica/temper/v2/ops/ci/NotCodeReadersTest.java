package org.pragmatica.temper.v2.ops.ci;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// O-1221-PROC item 3 (supersedes the heavy-only C-HEAVY-REQ F1 guard): CI skips a tier's tests on a change touches-code.sh calls not code
/// (docs/, *.md, ops/v2/provision/terms/*.toml), except the classes v2/ci/not-code-readers.txt names for the changed files. That is sound only
/// while the registry names every test class that reads such a file. The scan reads every test source of every v2 module: a source is a
/// candidate when it names a not-code path form, or when it reads a directory (walk, list, the root-io gate scans) and reaches the repository
/// (`Path.of("..", ".."`). Each candidate is a reader line (`<glob> <Class>`) or a not-a-reader line (`- <Class> <reason>`), and nothing else is.
/// Limit: a helper that walks a repo directory on behalf of a class is a candidate itself; a script under test that reads a not-code file is
/// not traced (none does today: the ops scripts read their terms from the --src tree a fixture builds).
class NotCodeReadersTest {
    private static final Path V2 = Path.of("..").toAbsolutePath().normalize();
    private static final Path REGISTRY = V2.resolve("ci/not-code-readers.txt");
    private static final Pattern NOT_CODE_FORMS = Pattern.compile("\\.md\"|\"docs/|\"docs\"|provision/terms|\"provision\", \"terms\"");
    private static final Pattern DIRECTORY_READ = Pattern.compile("Files\\.(walk|list|newDirectoryStream|find)\\(|scanOps\\(|scanDirectory\\(");
    private static final Pattern REPO_ESCAPE = Pattern.compile("Path\\.of\\(\"\\.\\.\", \"\\.\\.\"");

    static boolean candidate(String source) {
        return NOT_CODE_FORMS.matcher(source).find() || (DIRECTORY_READ.matcher(source).find() && REPO_ESCAPE.matcher(source).find());
    }

    /// class name -> test source, every module of the v2 reactor
    private static Map<String, Path> testSources() throws IOException {
        var sources = new TreeMap<String, Path>();

        try (Stream<Path> modules = Files.list(V2)) {
            for (var module : modules.filter(m -> Files.isDirectory(m.resolve("src/test/java"))).toList()) {
                try (Stream<Path> files = Files.walk(module.resolve("src/test/java"))) {
                    files.filter(f -> f.toString().endsWith(".java")).forEach(f -> sources.put(f.getFileName().toString().replace(".java", ""), f));
                }
            }
        }
        return sources;
    }

    private static List<String[]> registryLines() throws IOException {
        return Files.readAllLines(REGISTRY).stream().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).map(l -> l.split("\\s+", 3)).toList();
    }

    private static TreeSet<String> readers() throws IOException {
        var out = new TreeSet<String>();

        registryLines().stream().filter(f -> !f[0].equals("-")).forEach(f -> out.add(f[1]));
        return out;
    }

    private static TreeSet<String> notReaders() throws IOException {
        var out = new TreeSet<String>();

        for (var f : registryLines().stream().filter(f -> f[0].equals("-")).toList()) {
            assertThat(f).as("<<not-a-reader line for %s gives a reason>>", f[1]).hasSize(3);
            out.add(f[1]);
        }
        return out;
    }

    @Test
    void everyCandidateIsARegisteredReaderOrANamedNotAReader() throws IOException {
        var candidates = new TreeSet<String>();

        for (var e : testSources().entrySet()) {
            if (candidate(Files.readString(e.getValue()))) {
                candidates.add(e.getKey());
            }
        }
        var registered = new TreeSet<>(readers());

        registered.addAll(notReaders());
        assertThat(candidates).as("<<classes that may read a not-code file: list them in v2/ci/not-code-readers.txt>>").isSubsetOf(registered);
        assertThat(registered).as("<<registry lines with no candidate behind them: stale>>").isSubsetOf(candidates);
    }

    @Test
    void everyReaderIsARunnableOpsTestsClass() throws IOException {
        var sources = testSources();

        assertThat(readers()).isNotEmpty();
        for (var c : readers()) {
            assertThat(c).as("<<a reader is a test class the shards run>>").matches(".*(Test|IT)");
            assertThat(sources.get(c)).as("<<reader %s: only ops-tests runs on a not-code change; the v2 job is skipped>>", c)
                                      .isNotNull()
                                      .startsWith(V2.resolve("ops-tests"));
        }
        assertThat(readers()).as("<<a reader line is <glob> <Class>, nothing more>>").allSatisfy(c -> assertThat(c).doesNotContain(" "));
        assertThat(registryLines().stream().filter(f -> !f[0].equals("-"))).allSatisfy(f -> assertThat(f).hasSize(2));
    }

    @Test
    void theDetectorCatchesEachReadingForm() {
        assertThat(candidate("var p = OPS.resolve(\"provision/REHEARSAL.md\");")).isTrue();
        assertThat(candidate("Path.of(\"..\", \"..\", \"ops\", \"v2\", \"provision\", \"terms\")")).isTrue();
        assertThat(candidate("Path.of(\"..\", \"..\", \"docs\")")).isTrue();
        assertThat(candidate("static final Path OPS = Path.of(\"..\", \"..\", \"ops\", \"v2\"); Files.walk(OPS)")).isTrue();
        assertThat(candidate("RootIoGate.scanDirectory(Path.of(\"..\", \"..\", \"ops\", \"v2\").resolve(d), true)")).isTrue();
        assertThat(candidate("static final Path S = Path.of(\"..\", \"..\", \"ops\", \"v2\", \"install\", \"temper-install\");")).isFalse();
        assertThat(candidate("Files.walk(tmp)")).isFalse();
    }

    private static final Pattern RESOURCE = Pattern.compile("<resource>(.*?)</resource>", Pattern.DOTALL);

    @Test
    void aPomResourceOutsideItsModuleNamesItsFilesAndNoNotCodeOne() throws IOException {
        var outside = new ArrayList<String>();

        try (Stream<Path> poms = Files.walk(V2, 2)) {
            for (var pom : poms.filter(p -> p.getFileName().toString().equals("pom.xml")).toList()) {
                var m = RESOURCE.matcher(Files.readString(pom));

                while (m.find()) {
                    var block = m.group(1);

                    if (block.contains("<directory>../")) {
                        outside.add(pom + ": " + block.strip());
                        assertThat(block).as("<<%s: a resource from outside the module lists its includes>>", pom).contains("<includes>");
                        assertThat(block).as("<<%s: includes no not-code file>>", pom).doesNotContainPattern("<include>[^<]*(\\.md|\\.toml|docs|terms)[^<]*</include>");
                    }
                }
            }
        }
        assertThat(outside).as("<<the scan reaches temper-agent's resources from ops/v2/provision>>").isNotEmpty();
    }
}
