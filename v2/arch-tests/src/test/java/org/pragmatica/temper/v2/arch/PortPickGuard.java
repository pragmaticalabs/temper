package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/// The rule behind #432, on test SOURCES (the classes of other modules' tests are not on this module's classpath): no test picks a port by binding port 0, reading the number and closing the
/// socket, because any process on a shared host can take the port before the number is used. `new ServerSocket(0...)` and the no-arg `new ServerSocket()` are banned in every test source of the
/// repo, as are the other ways to bind port 0 and keep only the number (see `BANNED`); the ways to obtain a port are `PortAcquisition` (ops-tests: a held listener, or a hand-off that proves the consumer owns the port), `UnlistenedPort` (temper-cli: a bound socket that never
/// listens), or a server that binds port 0 itself (`HttpServer.create(new InetSocketAddress(.., 0), ..)`), none of which spells the banned form. Comments and string literals are not read.
final class PortPickGuard {
    /// The only files that may spell the banned form, by path under the repo root. `PortAcquisition` picks and releases (that is its job); `UnlistenedPort` (temper-agent and temper-cli, one copy each: no shared test module) binds port 0 on a socket it HOLDS. `SoakSleepTest` binds a listener that IS its fixture and holds it in
    /// a static field (the soak harness reads the number from `target/soak-child`); `holdsItStatically` is checked for it.
    static final Set<String> ALLOWED = Set.of("v2/ops-tests/src/test/java/org/pragmatica/temper/v2/ops/PortAcquisition.java",
                                              "ops/v2/soak/soak-sleeper/src/test/java/org/pragmatica/soak/SoakSleepTest.java",
                                              "v2/temper-agent/src/test/java/org/pragmatica/temper/v2/agent/UnlistenedPort.java",
                                              "v2/temper-cli/src/test/java/org/pragmatica/temper/v2/cli/adapter/UnlistenedPort.java");
    static final String SOAK = "ops/v2/soak/soak-sleeper/src/test/java/org/pragmatica/soak/SoakSleepTest.java";

    private static final String ZERO_ADDRESS = "new\\s+(?:[\\w.]+\\.)?InetSocketAddress\\s*\\((?:[^;()]|\\([^;()]*\\))*?\\b0\\s*\\)";
    /// The forms: `new ServerSocket(0..)` / `new ServerSocket()`; a socket address with port 0 (the argument of `bind(..)`, or held in a variable first); `bind(null)`. `ServerSocketChannel.open().bind(..)`
    /// and `new ServerSocket()` + `bind(..)` are covered by the last two, whatever the receiver. A server that binds port 0 itself, `HttpServer.create(new InetSocketAddress(.., 0), ..)`, is cut out first.
    private static final Pattern BANNED = Pattern.compile("new\\s+(?:[\\w.]+\\.)?ServerSocket\\s*\\(\\s*(0\\s*[,)]|\\))|" + ZERO_ADDRESS + "|\\.bind\\s*\\(\\s*null\\s*[,)]");
    private static final Pattern SELF_BINDING_SERVER = Pattern.compile("HttpServer\\s*\\.\\s*create\\s*\\(\\s*" + ZERO_ADDRESS);
    private static final Pattern NOT_CODE = Pattern.compile("\"\"\"[\\s\\S]*?\"\"\"|/\\*[\\s\\S]*?\\*/|//[^\\n]*|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])'");
    private static final Pattern HELD = Pattern.compile("private\\s+static\\s+ServerSocket\\s+held\\s*;");

    private PortPickGuard() {}

    /// Banned spellings in one source as `name:line: spelling`, comments and literals blanked in place (line numbers stay true); empty when none.
    static List<String> violations(String name, String source) {
        var code = blank(SELF_BINDING_SERVER, blank(NOT_CODE, source));
        var found = new ArrayList<String>();

        BANNED.matcher(code).results().forEach(m -> found.add(name + ":" + lineOf(code, m.start()) + ": " + m.group().replaceAll("\\s+", " ")));

        return found;
    }

    /// Every match replaced by spaces of the same length, line breaks kept, so offsets and line numbers of the rest do not move.
    private static String blank(Pattern pattern, String source) {
        return pattern.matcher(source).replaceAll(m -> m.group().replaceAll("[^\\n]", " "));
    }

    private static int lineOf(String code, int offset) {
        return (int) code.substring(0, offset).chars().filter(c -> c == '\n').count() + 1;
    }

    static boolean holdsItStatically(String source) {
        return HELD.matcher(source).find();
    }

    /// Every banned spelling in the test sources under `repo` (`v2/*/src/test/java`, `ops/**/src/test/java`), except in `ALLOWED` files.
    static List<String> violationsUnder(Path repo) throws IOException {
        var found = new ArrayList<String>();

        for (var file : testSources(repo)) {
            var relative = repo.relativize(file).toString().replace('\\', '/');

            if (!ALLOWED.contains(relative)) {
                found.addAll(violations(relative, Files.readString(file)));
            }
        }

        return found;
    }

    static List<Path> testSources(Path repo) throws IOException {
        var roots = new ArrayList<Path>();

        for (var top : List.of("v2", "ops")) {
            if (Files.isDirectory(repo.resolve(top))) {
                roots.add(repo.resolve(top));
            }
        }

        var files = new ArrayList<Path>();

        for (var root : roots) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> f.toString().replace('\\', '/').contains("/src/test/java/"))
                    .filter(f -> !f.toString().replace('\\', '/').contains("/target/"))
                    .forEach(files::add);
            }
        }

        return files;
    }
}
