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
/// repo, as are the other ways to bind port 0 and keep only the number (see `banned`); the ways to obtain a port are `PortAcquisition` (ops-tests: a held listener, or a hand-off that proves the consumer owns the port), `UnlistenedPort` (temper-cli: a bound socket that never
/// listens), or a server that binds port 0 itself (`HttpServer.create(new InetSocketAddress(.., 0), ..)`), none of which spells the banned form. A server or fixture stopped or closed in a test method (not an `@After*` method or a `close`) after the same source read its port is also red: the number then names nothing the test holds ("nothing listens here" must use the held helpers). Comments and string literals are not read.
final class PortPickGuard {
    /// The only files that may spell the banned form, by path under the repo root. `PortAcquisition` picks and releases (that is its job); `UnlistenedPort` (temper-agent and temper-cli, one copy each: no shared test module) binds port 0 on a socket it HOLDS. `SoakSleepTest` binds a listener that IS its fixture and holds it in
    /// a static field (the soak harness reads the number from `target/soak-child`); `holdsItStatically` is checked for it.
    static final Set<String> ALLOWED = Set.of("v2/ops-tests/src/test/java/org/pragmatica/temper/v2/ops/PortAcquisition.java",
                                              "ops/v2/soak/soak-sleeper/src/test/java/org/pragmatica/soak/SoakSleepTest.java",
                                              "v2/temper-agent/src/test/java/org/pragmatica/temper/v2/agent/UnlistenedPort.java",
                                              "v2/temper-cli/src/test/java/org/pragmatica/temper/v2/cli/adapter/UnlistenedPort.java");
    static final String SOAK = "ops/v2/soak/soak-sleeper/src/test/java/org/pragmatica/soak/SoakSleepTest.java";

    private static final String ZERO = "(?:0[xX]0+|0[bB]0+|0+)[lL]?";
    /// A zero literal, or a name this source assigns a zero literal to (`int z = 0;`, `static final int ANY = 0;`): `ServerSocket(z)` is the same pick as `ServerSocket(0)`.
    private static final Pattern ZERO_NAME = Pattern.compile("\\b(\\w+)\\s*=\\s*" + ZERO + "\\s*;");
    private static final Pattern NOT_CODE = Pattern.compile("\"\"\"[\\s\\S]*?\"\"\"|/\\*[\\s\\S]*?\\*/|//[^\\n]*|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])'");
    private static final Pattern HELD = Pattern.compile("private\\s+static\\s+ServerSocket\\s+held\\s*;");
    /// An explicit stop or close of a server, as a statement receiver.
    private static final Pattern RELEASE = Pattern.compile("\\b(\\w+)\\s*\\.\\s*(?:stop\\s*\\(\\s*[\\w.]+\\s*\\)|close\\s*\\(\\s*\\))");
    private static final Pattern NOT_A_METHOD = Pattern.compile("^(?:if|for|while|switch|catch|try|synchronized|else|do)\\b|->|\\bnew\\b|\\b(?:class|interface|enum|record)\\b");
    private static final Pattern ANNOTATION = Pattern.compile("@[\\w.]+(?:\\([^)]*\\))?");

    private PortPickGuard() {}

    /// Arguments up to `depth` parentheses deep, none crossing a `;`.
    private static String arguments(int depth) {
        var level = "[^;()]*";

        for (var i = 0; i < depth; i++) {
            level = "(?:[^;()]|\\(" + level + "\\))*";
        }

        return level;
    }

    private static String zero(String source) {
        var names = new StringBuilder(ZERO);

        ZERO_NAME.matcher(source).results().forEach(m -> names.append('|').append(Pattern.quote(m.group(1))));

        return "(?<![\\w.])(?:" + names + ")(?![\\w.])";
    }

    /// `new InetSocketAddress(.., 0)` and `InetSocketAddress.createUnresolved(.., 0)`, the address nested up to four parentheses deep.
    private static String zeroAddress(String zero) {
        return "(?:new\\s+(?:[\\w.]+\\.)?InetSocketAddress|InetSocketAddress\\s*\\.\\s*createUnresolved)\\s*\\(" + arguments(4) + "?" + zero + "\\s*\\)";
    }

    /// The forms: `new ServerSocket(0..)` / `new ServerSocket()` / `new DatagramSocket(0)` / `new DatagramSocket()` and `factory.createServerSocket(0)` / `()`, the zero parenthesised or held in a variable; a socket
    /// address with port 0 (the argument of `bind(..)`, or held in a variable first); `bind(null)`. `ServerSocketChannel.open().bind(..)` and `new ServerSocket()` + `bind(..)` are covered by the last two, whatever the receiver.
    /// A server that binds port 0 itself, `HttpServer.create(new InetSocketAddress(.., 0), ..)`, is cut out first.
    private static Pattern banned(String zero) {
        var port = "(?:\\(\\s*(?:\\(\\s*)*" + zero + "\\s*(?:\\)\\s*)*[,)]|\\(\\s*\\))";

        return Pattern.compile("new\\s+(?:[\\w.]+\\.)?(?:ServerSocket|DatagramSocket)\\s*" + port + "|\\.\\s*createServerSocket\\s*" + port + "|" + zeroAddress(zero) + "|\\.bind\\s*\\(\\s*null\\s*[,)]");
    }

    /// Banned spellings in one source as `name:line: spelling`, comments and literals blanked in place (line numbers stay true); empty when none.
    static List<String> violations(String name, String source) {
        var code = blank(NOT_CODE, source);
        var zero = zero(code);
        var scanned = blank(Pattern.compile("HttpServer\\s*\\.\\s*create\\s*\\(\\s*" + zeroAddress(zero)), code);
        var found = new ArrayList<String>();

        banned(zero).matcher(scanned).results().forEach(m -> found.add(name + ":" + lineOf(scanned, m.start()) + ": " + m.group().replaceAll("\\s+", " ")));
        RELEASE.matcher(code).results().filter(m -> portWasRead(code, m.group(1)) && !inTeardown(code, m.start())).forEach(m -> found.add(name + ":" + lineOf(code, m.start()) + ": " + m.group().replaceAll("\\s+", " ") + " after its port was read"));

        return found;
    }

    /// The source takes a port number from `server` (`getAddress().getPort()`, `getLocalPort()`, `getPort()`, or a `url()` / `port()` accessor of a fixture).
    private static boolean portWasRead(String code, String server) {
        return Pattern.compile("(?<![\\w.])" + Pattern.quote(server) + "\\s*\\.\\s*(?:getAddress\\s*\\(\\s*\\)\\s*\\.\\s*getPort|getLocalPort|getPort|url|port)\\s*\\(").matcher(code).find();
    }

    /// The release sits in a method that tears the fixture down (an `@After*` method, or one named `close`), where stopping is the point; anywhere else the number it read now names nothing the test holds.
    private static boolean inTeardown(String code, int position) {
        var depth = 0;

        for (var i = position - 1; i >= 0; i--) {
            var c = code.charAt(i);

            if (c == '}') {
                depth++;
            } else if (c == '{' && depth > 0) {
                depth--;
            } else if (c == '{') {
                var header = headerBefore(code, i);

                if (header.endsWith(")") || header.matches("(?s).*\\)\\s*throws\\s+[^)]*")) {
                    var bare = ANNOTATION.matcher(header).replaceAll(" ").trim();

                    if (!bare.isEmpty() && !NOT_A_METHOD.matcher(bare).find() && !header.endsWith("->")) {
                        return header.contains("@After") || bare.substring(0, bare.indexOf('(')).trim().matches("(?s).*\\bclose");
                    }
                }
            }
        }

        return false;
    }

    private static String headerBefore(String code, int brace) {
        var start = brace - 1;

        while (start >= 0 && ";{}".indexOf(code.charAt(start)) < 0) {
            start--;
        }

        return code.substring(start + 1, brace).trim();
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
