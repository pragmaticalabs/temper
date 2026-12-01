package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/// The S0A scan: a textual census of every place in `ops/` and `temper-*` main sources that puts a ticket file into a queue's
/// `waiting/` or `running/`, or that starts v1 work without one, compared with a pinned list (`PINNED`), plus the rule that every
/// entrance that ADMITS work calls `closed_v2` (the CLOSED-V2 check of `bb-queue-lib.sh`) first.
///
/// What it finds, per file (comment lines are skipped):
/// - WRITE:  a redirect `>` or `cp`/`tee`/`touch`/`ln`/`install` whose target is a path through `waiting/` or `running/`, or a variable
///           assigned from such a path (directly or through other such variables, in the same file): an enqueue. It must have a `closed_v2`
///           call between the nearest `flock <fd>` before it and itself.
/// - WRITE also covers `dd of=<target>` (fix round 1).
/// - APPEND: `>>` to such a target: it extends a ticket that exists (guarded by `-f` or by construction) but creates one if it does not,
///           so its count per file is pinned too.
/// - MOVE:   `mv` into such a target: an admitted ticket changing directory (waiting to running), never a new ticket.
/// - DIRECT: an occurrence of `bb-build-direct` that executes it (the host-only vendored build, BB_QUEUE=0): no ticket, but v1 work. It
///           must have a `closed_v2` call after the nearest block boundary (`if`/`elif`/`else`/`then`/`fi`/`case`/`esac`/`done`) before it.
///           An occurrence that is the operand of a test operator (`[`/`[[`/`test` with `-e -f -x -r -s ...`) is a READ of the file, not a
///           launch (CTO ruling C-J2); that is decided per OCCURRENCE, so `[ -x "$T/bb-build-direct" ] && "$T/bb-build-direct"` is ONE site.
/// - MAVEN:  a line in `ops/bb` that runs maven. These are the job of a ticket already granted (bb-build's job subshell and the helpers it
///           calls), so they are pinned, not guarded: a new one is a new path to v1 work and must be put on the list on purpose.
/// Java: a `temper-*` main source that names `bb-build-direct`, or that mentions a `waiting`/`running` path next to a file-write call or a
/// process launch (`ProcessBuilder`, `Runtime.exec`; fix round 1) in the same file.
///
/// Limits, on purpose (see the facts file): it reads text, not behaviour. It cannot see a write whose path is built from a command
/// substitution (`$(...)`), from a directory variable that is not assigned a literal `waiting`/`running` path in the same file, from a
/// loop over directory names (`for d in waiting running; ... > "$Q/$d/$ID"`), from `eval`, or from a file that this scan does not read
/// (anything outside `ops/` and `temper-*/src/main`, or the host-only `~/tools/bb-build-direct`). It cannot tell a `closed_v2` call that works
/// from one that is neutered by anything but `|| true` / `|| :` on its own line (a dead branch, a `closed_v2` in a comment-in-code), and `closed_v2` placed after dedup but before the write satisfies its ordering rule
/// (the behaviour rows of BbClosedV2IT cover that).
final class ClosedV2Scan {
    enum Kind { WRITE, APPEND, MOVE, DIRECT, MAVEN }

    record Site(String file, int line, Kind kind, String text) {
        @Override
        public String toString() {
            return file + ":" + line + " " + kind + " " + text;
        }
    }

    /// kind|file -> number of sites. Anything not here is not allowed; a count that differs is a finding either way.
    static final Map<String, Integer> PINNED = Map.ofEntries(
        // the two enqueue sites: every WRITE is also checked for a closed_v2 call under the queue lock
        Map.entry("WRITE|ops/bb/bb-build", 1),
        Map.entry("WRITE|ops/bb/bb-hold", 1),
        // a ticket that exists is extended (APPEND) or moves waiting -> running -> done (MOVE); none of these admits new work
        Map.entry("APPEND|ops/bb/bb-build", 6),
        Map.entry("APPEND|ops/bb/bb-hold", 3),
        Map.entry("APPEND|ops/bb/bb-queue", 3),
        Map.entry("APPEND|ops/bb/bb-queue-lib.sh", 5),
        Map.entry("MOVE|ops/bb/bb-build", 1),
        Map.entry("MOVE|ops/bb/bb-hold", 1),
        Map.entry("MOVE|ops/bb/bb-queue-lib.sh", 2),
        // the third entrance: BB_QUEUE=0 runs a build with no ticket; guarded (closed_v2 in its block)
        Map.entry("DIRECT|ops/bb/bb-build", 1),
        // maven launches of a GRANTED ticket's job (bb-build's job subshell and the helpers it calls); reached only after an enqueue site passed
        Map.entry("MAVEN|ops/bb/bb-build", 3),
        Map.entry("MAVEN|ops/bb/bb-netns-run", 1),
        Map.entry("MAVEN|ops/bb/bb-jbct-bootstrap", 1),
        Map.entry("MAVEN|ops/bb/bb-cp-record", 1));

    private static final String DIR = "(?:^|[/$}\"'=])(?:waiting|running)\\b";
    private static final Pattern DIR_RE = Pattern.compile(DIR);
    private static final Pattern ASSIGN = Pattern.compile("(?:^|[;{(&|\\s])(?:local\\s+|export\\s+)?([A-Za-z_]\\w*)\\s*=\\s*((?:\"[^\"]*\"|'[^']*'|\\S)*)");
    private static final Pattern REDIRECT = Pattern.compile("(?<![<>&|\\d])\\d*(>>?)(?![>&(])\\s*(\"[^\"]*\"|'[^']*'|[^\\s;|&)]+)");
    private static final Pattern COMMAND = Pattern.compile("\\b(mv|cp|ln|touch|tee|install)\\b([^;|&\\n]*)");
    private static final Pattern DD = Pattern.compile("\\bdd\\b[^;|&\\n]*?\\bof=(\"[^\"]*\"|'[^']*'|[^\\s;|&)]+)");
    private static final Pattern NEUTERED = Pattern.compile("closed_v2\\b[^#]*\\|\\|\\s*(?:true\\b|:(?:\\s|;|$))");
    private static final Pattern PROCESS_LAUNCH = Pattern.compile("ProcessBuilder|Runtime\\.getRuntime\\(\\)\\.exec");
    private static final Pattern PY_WRITE = Pattern.compile("open\\([^)]*,\\s*['\"][wax]|\\.write_text\\(|os\\.(rename|replace|symlink)\\(|shutil\\.(copy|move)");
    private static final Pattern FLOCK = Pattern.compile("\\bflock\\s+\\d+\\b");
    private static final Pattern BOUNDARY = Pattern.compile("^\\s*(if|elif|else|then|fi|case|esac|done)\\b");
    private static final Pattern DIRECT = Pattern.compile("/bb-build-direct\\b|\\bexec\\s+bb-build-direct\\b");
    /// What precedes a path occurrence that is a test operand: an opening `[`/`[[`/`test`, no closing bracket, no command separator (`;` `&` `|`) and no substitution or group (`(` `)` backtick)
    /// yet (so the operator and its operand belong to ONE test command), a file test operator, then
    /// the operand's own start: no whitespace between the operator's word and the occurrence, and none of the characters that end a word
    /// or start another command (separators, parentheses, backtick, redirections), unspaced or not.
    private static final Pattern TEST_OPERAND = Pattern.compile("(?:^|[\\s;&|(!])(?:\\[\\[?|test)\\s+(?:[^\\];&|()`]*?\\s)?-[efxrsdLhwk]\\s+[^\\s;&|()`<>]*$");
    private static final Pattern MAVEN = Pattern.compile("(?:^|[\\s;&|(])\"?\\$\\{?(?:MVN|BB_TEST_MVN)\\}?\"?(?:\\s|$)"
                                                         + "|\\bmvn\\s+(?:-|install\\b|clean\\b|test\\b|verify\\b|package\\b)"
                                                         + "|\\[\\s*mvn\\s*,");
    private static final Pattern JAVA_WRITE = Pattern.compile("Files\\.(write|newBufferedWriter|createFile|move|copy|writeString|createTempFile)|FileWriter|FileOutputStream|PrintWriter|RandomAccessFile");

    private ClosedV2Scan() {}

    /// Every problem under `root` (empty = clean): the layout is `<root>/ops/**` and `<root>/temper-*/src/main/**`.
    static List<String> problems(Path root) throws IOException {
        var sites = new ArrayList<Site>();
        var problems = new ArrayList<String>();

        for (var file : opsFiles(root)) {
            scanScript(root, file, sites, problems);
        }
        for (var file : javaFiles(root)) {
            scanJava(root, file, problems);
        }
        var counts = new TreeMap<String, Integer>();

        sites.forEach(site -> counts.merge(site.kind() + "|" + site.file(), 1, Integer::sum));
        for (var key : counts.keySet()) {
            var expected = PINNED.getOrDefault(key, 0);

            if (!expected.equals(counts.get(key))) {
                problems.add(key + ": " + counts.get(key) + " site(s), the list pins " + expected + (expected == 0 ? " (not on the list)" : "") + "; "
                             + sites.stream().filter(s -> (s.kind() + "|" + s.file()).equals(key)).map(s -> "line " + s.line()).toList());
            }
        }
        PINNED.forEach((key, expected) -> {
            if (!counts.containsKey(key)) {
                problems.add(key + ": 0 site(s), the list pins " + expected + " (the site is gone or no longer recognised)");
            }
        });
        return problems;
    }

    /// Every site found, for the report and for the pinned list.
    static List<Site> sites(Path root) throws IOException {
        var sites = new ArrayList<Site>();

        for (var file : opsFiles(root)) {
            scanScript(root, file, sites, new ArrayList<>());
        }
        return sites;
    }

    private static List<Path> opsFiles(Path root) throws IOException {
        var ops = root.resolve("ops");

        if (!Files.isDirectory(ops)) {
            return List.of();
        }
        try (Stream<Path> all = Files.walk(ops)) {
            return all.filter(Files::isRegularFile)
                      .filter(p -> !p.getFileName().toString().matches(".*\\.(md|service|timer|example|jar|class)|test.*"))
                      .filter(p -> !root.relativize(p).toString().contains("/test/"))
                      .sorted()
                      .toList();
        }
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        try (Stream<Path> top = Files.list(root)) {
            var mains = top.filter(p -> p.getFileName().toString().startsWith("temper-"))
                           .map(p -> p.resolve("src/main"))
                           .filter(Files::isDirectory)
                           .toList();
            var files = new ArrayList<Path>();

            for (var main : mains) {
                try (Stream<Path> all = Files.walk(main)) {
                    all.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
                }
            }
            files.sort(Path::compareTo);
            return files;
        }
    }

    private static boolean comment(String line) {
        return line.stripLeading().startsWith("#");
    }

    private static boolean callOfCheck(String line) {
        return !comment(line) && line.contains("closed_v2") && !line.matches(".*closed_v2\\s*\\(\\).*") && !NEUTERED.matcher(line).find();
    }

    private static void scanScript(Path root, Path file, List<Site> sites, List<String> problems) throws IOException {
        var rel = root.relativize(file).toString();
        var lines = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).split("\n", -1);
        var tainted = taint(lines);
        var bb = rel.startsWith("ops/bb/");

        for (int i = 0; i < lines.length; i++) {
            var line = lines[i];

            if (comment(line)) {
                continue;
            }
            var at = i + 1;
            var redirect = REDIRECT.matcher(line);

            while (redirect.find()) {
                var target = redirect.group(2);

                if (reachesQueue(target, tainted)) {
                    var kind = redirect.group(1).equals(">>") ? Kind.APPEND : Kind.WRITE;
                    var site = new Site(rel, at, kind, target);

                    sites.add(site);
                    if (kind == Kind.WRITE) {
                        guardedByLock(lines, i, site, problems);
                    }
                }
            }
            var command = COMMAND.matcher(line);

            while (command.find()) {
                var args = command.group(2);

                if (reachesQueue(args, tainted)) {
                    var mv = command.group(1).equals("mv");
                    var site = new Site(rel, at, mv ? Kind.MOVE : Kind.WRITE, command.group(1) + " " + args.strip());

                    sites.add(site);
                    if (!mv) {
                        guardedByLock(lines, i, site, problems);
                    }
                }
            }
            var dd = DD.matcher(line);

            while (dd.find()) {
                if (reachesQueue(dd.group(1), tainted)) {
                    var site = new Site(rel, at, Kind.WRITE, "dd of=" + dd.group(1));

                    sites.add(site);
                    guardedByLock(lines, i, site, problems);
                }
            }
            if (PY_WRITE.matcher(line).find() && reachesQueue(line, tainted)) {
                var site = new Site(rel, at, Kind.WRITE, line.strip());

                sites.add(site);
                guardedByLock(lines, i, site, problems);
            }
            var direct = DIRECT.matcher(line);

            while (bb && direct.find()) {
                if (direct.group().startsWith("/") && TEST_OPERAND.matcher(line.substring(0, direct.start())).find()) {
                    continue;
                }
                var site = new Site(rel, at, Kind.DIRECT, line.strip());

                sites.add(site);
                guardedByBlock(lines, i, site, problems);
            }
            if (bb && MAVEN.matcher(line).find() && !line.matches(".*\\b(echo|refuse|die|printf)\\b.*")) {
                sites.add(new Site(rel, at, Kind.MAVEN, line.strip()));
            }
        }
    }

    private static java.util.Set<String> taint(String[] lines) {
        var tainted = new java.util.HashSet<String>();
        boolean changed = true;

        while (changed) {
            changed = false;
            for (var line : lines) {
                if (comment(line)) {
                    continue;
                }
                var m = ASSIGN.matcher(line);

                while (m.find()) {
                    var name = m.group(1);
                    var rhs = m.group(2);

                    if (!tainted.contains(name) && !rhs.contains("$(") && reachesQueue(rhs, tainted)) {
                        tainted.add(name);
                        changed = true;
                    }
                }
            }
        }
        return tainted;
    }

    private static boolean reachesQueue(String text, java.util.Set<String> tainted) {
        if (DIR_RE.matcher(text).find()) {
            return true;
        }
        for (var name : tainted) {
            if (Pattern.compile("\\$\\{?" + name + "\\b").matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /// A WRITE needs a `closed_v2` call after the nearest `flock <fd>` before it and before it.
    private static void guardedByLock(String[] lines, int write, Site site, List<String> problems) {
        int lock = -1;

        for (int i = write; i >= 0; i--) {
            if (!comment(lines[i]) && FLOCK.matcher(lines[i]).find()) {
                lock = i;
                break;
            }
        }
        if (lock < 0) {
            problems.add(site + ": no `flock <fd>` before the write, so no CLOSED-V2 check can be under the queue lock");
            return;
        }
        for (int i = lock; i < write; i++) {
            if (callOfCheck(lines[i]) && (i > lock || lines[i].indexOf("closed_v2") > lines[i].indexOf("flock"))) {
                return;
            }
        }
        problems.add(site + ": no closed_v2 call between the queue lock (line " + (lock + 1) + ") and the write");
    }

    /// A DIRECT launch needs a `closed_v2` call in its own block, before it.
    private static void guardedByBlock(String[] lines, int launch, Site site, List<String> problems) {
        for (int i = launch - 1; i >= 0; i--) {
            if (callOfCheck(lines[i])) {
                return;
            }
            if (!comment(lines[i]) && BOUNDARY.matcher(lines[i]).find()) {
                break;
            }
        }
        problems.add(site + ": no closed_v2 call in its block before the launch");
    }

    private static void scanJava(Path root, Path file, List<String> problems) throws IOException {
        var text = Files.readString(file, StandardCharsets.UTF_8);
        var rel = root.relativize(file);

        if (text.contains("bb-build-direct")) {
            problems.add(rel + ": names bb-build-direct (a launch of v1 work outside the queue; not on the list)");
        }
        if (Pattern.compile("[\"/](waiting|running)[\"/]").matcher(text).find() && (JAVA_WRITE.matcher(text).find() || PROCESS_LAUNCH.matcher(text).find())) {
            problems.add(rel + ": names a waiting/running path and calls a file-write API or launches a process (a possible ticket write; not on the list)");
        }
    }

    public static void main(String[] args) throws IOException {
        var root = Path.of(args[0]).toAbsolutePath();

        if (args.length > 1 && args[1].equals("--sites")) {
            sites(root).forEach(System.out::println);
            return;
        }
        var problems = problems(root);

        problems.forEach(System.out::println);
        System.out.println(problems.isEmpty() ? "CLEAN" : problems.size() + " problem(s)");
        System.exit(problems.isEmpty() ? 0 : 1);
    }
}
