package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/// The text scanner behind [RootIoGateTest] (C-ROOT-IO condition 4). A root-run ops script reads as trusted, or writes, only through
/// `ops/v2/lib/root-io`; this finds every line of a script that does it another way, as `line: kind: text`.
///
/// Bash, per logical line (continuations joined, heredoc bodies and comments skipped, quoted text blanked except `$(...)` inside double
/// quotes, which is scanned): an output or input redirect to anything but `/dev/null|stderr|stdout|tty` or a descriptor dup; a writer
/// command (cp mv install mkdir tee touch ln chmod chown dd, `sed -i`) in command position; a file-reading command (cat grep awk sed
/// head tail sort wc cut diff md5sum sha256sum od...) that starts a pipeline, and ls find stat readlink realpath anywhere; a file test
/// (`[ -e`, `test -d`...); a host-command read outside `host-read` (getent, dpkg-query, passwd -S, systemctl show); `2>/dev/null |` in
/// a file without pipefail; `set -- $(...)`; `|| true` after a substitution or a root-io call; a root-io call substituted without its rc
/// kept; root-io found by PATH or a ROOT_IO taken from the environment.
/// Python: open, os file calls, os.path probes, shutil, pathlib, tempfile, glob, a subprocess of a writer or host reader, os.system.
/// Limits (state in the facts): it reads text, not a shell, so a command assembled at run time (`$cmd`) or hidden behind `eval` is not
/// seen; a text tool fed by a pipe from a file-reading command is covered by that command.
final class RootIoGate {
    private RootIoGate() {}

    /// Every check of the scanner by id. [RootIoGateMutationTest] switches one off at a time (the pattern is not evaluated) and requires
    /// a fixture row to turn green, so no check is decoration. `disabled` is empty in every other test.
    static final List<String> IDS = List.of("redirect-out", "redirect-in", "writer-command", "sed-i", "reader-first", "reader-always", "host-reader",
                                            "file-test", "devnull-pipe", "set-dashdash", "or-true", "rc-unread", "local-assign", "subst-assign", "bare-root-io",
                                            "root-io-assign", "py-open", "py-os", "py-probe", "py-modules", "py-subprocess", "py-shell", "py-root-io-assign");
    static volatile Set<String> disabled = Set.of();

    private static boolean on(String id) {
        return !disabled.contains(id);
    }

    private static final Set<String> SAFE_TARGETS = Set.of("/dev/null", "/dev/stderr", "/dev/stdout", "/dev/tty");
    private static final Set<String> WRITERS = Set.of("cp", "mv", "install", "mkdir", "tee", "touch", "ln", "chmod", "chown", "dd");
    private static final Set<String> READERS_WHEN_FIRST = Set.of("cat", "head", "tail", "grep", "egrep", "fgrep", "awk", "sed", "sort", "wc",
                                                                 "cut", "diff", "cmp", "md5sum", "sha256sum", "sha1sum", "od", "xxd", "strings",
                                                                 "file", "uniq", "tac", "rev", "paste", "comm", "join", "column");
    private static final Set<String> READERS_ALWAYS = Set.of("ls", "find", "stat", "readlink", "realpath", "dir", "du");
    private static final Set<String> HOST_READERS = Set.of("getent", "dpkg-query", "dpkg");
    private static final Set<String> PREFIXES = Set.of("if", "while", "until", "then", "else", "elif", "do", "!", "exec", "command", "sudo",
                                                       "env", "time", "nohup", "builtin", "eval");

    private static final Pattern ARITHMETIC = Pattern.compile("\\$?\\(\\(.*?\\)\\)");
    private static final Pattern REDIRECT_OUT = Pattern.compile("(?<![<>\\w-])(?:\\d*|&)>{1,2}\\|?(?!&)\\s*(\\S*)");
    private static final Pattern REDIRECT_IN = Pattern.compile("(?<![<\\w&])<(?![<(&])\\s*(\\S*)");
    private static final Pattern FILE_TEST = Pattern.compile("(?<![\\w-])(?:\\[\\[?|test)\\s+(?:!\\s+)?-[efdLhrwxsSbcpugkONG]\\s");
    private static final Pattern DEV_NULL_PIPE = Pattern.compile("2>\\s*/dev/null[^|;]*\\|(?!\\|)");
    private static final Pattern SET_DASHDASH = Pattern.compile("\\bset\\s+--\\s+(\\$\\(|`)");
    private static final Pattern OR_TRUE = Pattern.compile("\\|\\|\\s*(?:true|:)(?=\\s|;|$|\\))");
    /// `|| x=value` drops the status, except `|| rc=$?`, which keeps it; only a root-io call is judged by this form.
    private static final Pattern OR_ASSIGN = Pattern.compile("\\|\\|\\s*[A-Za-z_]\\w*\\+?=(?!\\$\\?)");
    /// `|| rc=$?` keeps the status only if rc is read afterwards: a `$rc` / `${rc` / `(( rc` later in the file. Static limit: ANY later read of
    /// that name counts (another function, a reassignment in between, a branch not taken), so this is a floor, not a flow analysis.
    private static final Pattern RC_CAPTURE = Pattern.compile("\\|\\|\\s*([A-Za-z_]\\w*)=\\$\\?");
    private static final Pattern ROOT_IO_WORD = Pattern.compile("root-io|ROOT_IO|rootio");
    private static final Pattern SUBST_ASSIGN_ROOT_IO = Pattern.compile("=\\s*\"?\\$\\([^)]*(root-io|ROOT_IO)");
    private static final Pattern LOCAL_ASSIGN = Pattern.compile("^\\s*(local|declare|export|readonly|typeset)\\b[^=]*=\\s*\"?\\$\\(");
    private static final Pattern RC_KEPT = Pattern.compile("\\|\\||&&|\\$\\?|^\\s*(?:if|while|until|case)\\b|^\\s*\\[|;\\s*then\\b");
    private static final Pattern BARE_ROOT_IO = Pattern.compile("(?<![\\w./$\"{-])root-io\\b(?![\\w./-])");
    private static final Pattern ROOT_IO_ASSIGN = Pattern.compile("^\\s*(?:readonly\\s+|declare\\s+(?:-r\\s+)?|export\\s+)?ROOT_IO=(.*)$");
    private static final Pattern PIPEFAIL = Pattern.compile("(?m)^\\s*set\\s+[^#\\n]*pipefail");
    private static final Pattern HEREDOC = Pattern.compile("(?<!<)<<(?!<)-?\\s*(['\"]?)(\\w+)\\1");

    private static final Pattern PY_OPEN = Pattern.compile("(?<![\\w.])open\\(");
    private static final Pattern PY_OS_WRITE = Pattern.compile("\\bos\\.(open|write|writev|makedirs|mkdir|rename|renames|replace|symlink|link|unlink|"
                                                               + "remove|removedirs|rmdir|chmod|chown|fchmod|fchown|lchown|truncate|ftruncate|utime|mkfifo|mknod|sendfile|"
                                                               + "listdir|scandir|walk|readlink|lstat|stat|fstat|access|system|popen|execv|execve|spawnv)\\(");
    private static final Pattern PY_PATH_PROBE = Pattern.compile("\\bos\\.path\\.(exists|lexists|isdir|isfile|islink|getsize|getmtime|samefile|ismount)\\b");
    private static final Pattern PY_MODULES = Pattern.compile("\\bshutil\\.|\\btempfile\\.|\\bglob\\.|\\bfileinput\\.|^\\s*(import|from)\\s+(pathlib|shutil|tempfile|glob|fileinput)\\b");
    private static final Pattern PY_SUBPROCESS_TOOL = Pattern.compile("subprocess\\.[^\\n]*[\"'](cp|mv|install|mkdir|tee|touch|ln|chmod|chown|dd|getent|dpkg-query|dpkg|cat|sed|awk)[\"']");
    private static final Pattern PY_SHELL = Pattern.compile("shell\\s*=\\s*True");
    private static final Pattern PY_ROOT_IO_ASSIGN = Pattern.compile("^\\s*ROOT_IO\\s*=(.*)$");

    /// The sites of `text` outside root-io, `python` choosing the language.
    static List<String> sites(String text, boolean python) {
        return python ? pythonSites(text) : bashSites(text);
    }

    /// True when `file` is a script this gate reads: a shebang line naming python/sh/bash, or a .py/.sh suffix. Data files are not.
    static Boolean isPython(Path file, String text) {
        var first = text.lines().findFirst().orElse("");
        var name = file.getFileName().toString();

        if (first.startsWith("#!")) {
            return first.contains("python") ? Boolean.TRUE : (first.contains("sh") ? Boolean.FALSE : null);
        }
        return name.endsWith(".py") ? Boolean.TRUE : (name.endsWith(".sh") ? Boolean.FALSE : null);
    }

    /// The data file, one path relative to the ops tree per line (`#` comments), naming the scripts the gate scans.
    static final String LIST_FILE = "lib/root-io-scripts.txt";

    /// The gate over the ops tree `ops`: evidence only over a non-empty, named file set. Findings: `NO-EVIDENCE: ...` when the tree or the
    /// list is missing, or when no script besides the exempt `lib/root-io` is listed and present (zero call sites scanned: never green);
    /// `MISSING: path` for a listed script that is not on disk; `UNLISTED: path` for a script in the tree that mentions root-io and is not
    /// listed (the list cannot fall behind); and, for every listed script, its banned forms as `path: line: kind: text`.
    static List<String> scanOps(Path ops) throws IOException {
        var base = ops.toAbsolutePath().normalize();
        var list = base.resolve(LIST_FILE);

        if (!Files.isRegularFile(list)) {
            return List.of("NO-EVIDENCE: " + list + " is not a file: the gate has no named file set to scan");
        }
        var listed = Files.readAllLines(list).stream().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).distinct().toList();
        var found = new ArrayList<String>();
        var scanned = 0;

        for (var path : listed) {
            var file = base.resolve(path).normalize();

            if (!file.startsWith(base) || !Files.isRegularFile(file)) {
                found.add("MISSING: " + path + " is listed in " + LIST_FILE + " and is not a file of the tree");
            } else if (!path.equals("lib/root-io")) {
                var text = Files.readString(file);
                var python = isPython(file, text);

                scanned++;
                if (python != null) {
                    sites(text, python).forEach(site -> found.add(path + ": " + site));
                }
            }
        }
        try (Stream<Path> all = Files.walk(base)) {
            for (var file : all.filter(Files::isRegularFile).sorted().toList()) {
                var path = base.relativize(file).toString();
                var text = Files.readString(file);

                if (!listed.contains(path) && isPython(file, text) != null && ROOT_IO_WORD.matcher(text).find()) {
                    found.add("UNLISTED: " + path + " mentions root-io and is not in " + LIST_FILE);
                }
            }
        }
        if (scanned == 0) {
            found.add(0, "NO-EVIDENCE: " + LIST_FILE + " names no script besides the exempt lib/root-io: zero call sites scanned");
        }
        return found;
    }

    /// Every script under `dir` except `lib/root-io` itself, as `relative path: line: kind: text`; empty when `dir` does not exist.
    static List<String> scanDirectory(Path dir, boolean exemptRootIo) throws IOException {
        var found = new ArrayList<String>();

        if (!Files.isDirectory(dir)) {
            return found;
        }
        try (Stream<Path> all = Files.walk(dir)) {
            for (var file : all.filter(Files::isRegularFile).sorted().toList()) {
                if (exemptRootIo && file.getFileName().toString().equals("root-io") && "lib".equals(file.getParent().getFileName().toString())) {
                    continue;
                }
                var text = Files.readString(file);
                var python = isPython(file, text);

                if (python != null) {
                    sites(text, python).forEach(site -> found.add(dir.getFileName() + "/" + dir.relativize(file) + ": " + site));
                }
            }
        }
        return found;
    }

    // ---- bash ----------------------------------------------------------------------------------------------------------------

    static List<String> bashSites(String text) {
        var found = new ArrayList<String>();
        var physical = text.split("\n", -1);
        var hasPipefail = PIPEFAIL.matcher(text).find();
        String heredocEnd = null;

        for (int i = 0; i < physical.length; i++) {
            var start = i;
            var line = physical[i];

            if (heredocEnd != null) {
                if (line.strip().equals(heredocEnd)) {
                    heredocEnd = null;
                }
                continue;
            }
            while (line.endsWith("\\") && i + 1 < physical.length) {
                line = line.substring(0, line.length() - 1) + " " + physical[++i];
            }
            if (line.stripLeading().startsWith("#")) {
                continue;
            }
            var heredoc = HEREDOC.matcher(ARITHMETIC.matcher(line).replaceAll(" "));

            if (heredoc.find()) {
                heredocEnd = heredoc.group(2);
            }
            for (var kind : lineKinds(line, hasPipefail)) {
                found.add((start + 1) + ": " + kind + ": " + line.strip());
            }
            if (on("rc-unread") && ROOT_IO_WORD.matcher(line).find()) {
                var capture = RC_CAPTURE.matcher(line);

                while (capture.find()) {
                    var name = Pattern.quote(capture.group(1));
                    var after = line.substring(capture.end()) + "\n" + String.join("\n", Arrays.copyOfRange(physical, i + 1, physical.length));

                    if (!Pattern.compile("\\$\\{?" + name + "\\b|\\(\\(\\s*[^)]*\\b" + name + "\\b").matcher(after).find()) {
                        found.add((start + 1) + ": rc captured but never read: " + line.strip());
                    }
                }
            }
        }
        return found;
    }

    private static List<String> lineKinds(String raw, boolean hasPipefail) {
        var kinds = new ArrayList<String>();
        var clean = sanitize(raw);

        clean = ARITHMETIC.matcher(clean).replaceAll(" ");
        clean = clean.replaceAll("\\s#.*$", "");
        if (clean.isBlank()) {
            return kinds;
        }
        if (on("devnull-pipe") && !hasPipefail && DEV_NULL_PIPE.matcher(clean).find()) {
            kinds.add("2>/dev/null | without pipefail");
        }
        if (on("set-dashdash") && SET_DASHDASH.matcher(clean).find()) {
            kinds.add("set -- $(...)");
        }
        if (on("or-true") && ((OR_TRUE.matcher(clean).find() && (raw.contains("$(") || ROOT_IO_WORD.matcher(raw).find()))
                              || (OR_ASSIGN.matcher(clean).find() && ROOT_IO_WORD.matcher(raw).find()))) {
            kinds.add("rc dropped by || true");
        }
        if (on("local-assign") && LOCAL_ASSIGN.matcher(raw).find() && ROOT_IO_WORD.matcher(raw).find()) {
            kinds.add("rc masked by local x=$(...)");
        } else if (on("subst-assign") && SUBST_ASSIGN_ROOT_IO.matcher(raw).find() && !RC_KEPT.matcher(raw).find()) {
            kinds.add("root-io rc not captured in $(...)");
        }
        if (on("bare-root-io") && BARE_ROOT_IO.matcher(clean).find()) {
            kinds.add("root-io found by PATH");
        }
        var assign = ROOT_IO_ASSIGN.matcher(raw);

        if (on("root-io-assign") && assign.find()) {
            var rhs = assign.group(1);

            if (rhs.contains(":-") || rhs.contains(":=") || !(rhs.contains("BASH_SOURCE") || rhs.contains("$0") || rhs.contains("HERE") || rhs.contains("dirname"))) {
                kinds.add("ROOT_IO not derived from the script's own location");
            }
        }
        var segmented = clean.replace("$(", " ; ").replace("<(", " <<< ; ").replace(">(", " ; ").replace("`", " ; ");

        redirects(segmented, kinds);
        if (on("file-test") && FILE_TEST.matcher(segmented).find()) {
            kinds.add("file test");
        }
        commands(segmented, kinds);
        return kinds;
    }

    private static void redirects(String line, List<String> kinds) {
        var out = REDIRECT_OUT.matcher(line);

        while (on("redirect-out") && out.find()) {
            var target = trimTarget(out.group(1));

            if (!target.isEmpty() && !target.startsWith(";") && !target.startsWith("<") && !SAFE_TARGETS.contains(target)) {
                kinds.add("redirect to a file");
                break;
            }
        }
        var in = REDIRECT_IN.matcher(line);

        while (on("redirect-in") && in.find()) {
            var target = trimTarget(in.group(1));

            if (!target.isEmpty() && !target.startsWith(";") && !target.startsWith("<") && !SAFE_TARGETS.contains(target)) {
                kinds.add("input redirect from a file");
                break;
            }
        }
    }

    /// The redirect target up to the first shell metacharacter: `/dev/null)` is `/dev/null`.
    private static String trimTarget(String raw) {
        var end = 0;

        while (end < raw.length() && ")|;&".indexOf(raw.charAt(end)) < 0) {
            end++;
        }
        return raw.substring(0, end);
    }

    private static void commands(String line, List<String> kinds) {
        for (var command : line.split(";|&&|\\|\\||\\n|\\(|\\)|\\{|\\}")) {
            var pipeline = command.split("\\|", -1);

            for (int p = 0; p < pipeline.length; p++) {
                var words = firstWords(pipeline[p]);

                if (words.isEmpty()) {
                    continue;
                }
                var cmd = words.get(0);
                var base = cmd.contains("/") ? cmd.substring(cmd.lastIndexOf('/') + 1) : cmd;
                var fed = p > 0 || pipeline[p].contains("<<");

                if (on("writer-command") && WRITERS.contains(base)) {
                    kinds.add("direct write command " + base);
                } else if (on("sed-i") && base.equals("sed") && words.stream().anyMatch(w -> w.startsWith("-i") || w.equals("--in-place"))) {
                    kinds.add("direct write command sed -i");
                } else if ((on("reader-always") && READERS_ALWAYS.contains(base)) || (on("reader-first") && READERS_WHEN_FIRST.contains(base) && !fed)) {
                    kinds.add("direct read command " + base);
                } else if (on("host-reader") && (HOST_READERS.contains(base)
                           || (base.equals("passwd") && words.stream().anyMatch(w -> w.equals("-S") || w.equals("--status")))
                           || (base.equals("systemctl") && words.contains("show")))) {
                    kinds.add("host read outside host-read: " + base);
                }
            }
        }
    }

    /// The words of a simple command from its command word on: leading VAR=value assignments, shell keywords and `act <id>` skipped.
    private static List<String> firstWords(String segment) {
        var words = new ArrayList<>(List.of(segment.strip().split("\\s+")));

        while (!words.isEmpty()) {
            var w = words.get(0);

            if (w.isEmpty() || PREFIXES.contains(w) || w.matches("[A-Za-z_]\\w*=.*")) {
                words.remove(0);
            } else if (w.equals("act") && words.size() > 2) {
                words.remove(0);
                words.remove(0);
            } else {
                break;
            }
        }
        return words;
    }

    /// Single-quoted text blanked, double-quoted text blanked except what sits inside `$(...)` or backticks, which is kept between `;`.
    static String sanitize(String s) {
        var out = new StringBuilder();
        var n = s.length();
        int i = 0;

        while (i < n) {
            var c = s.charAt(i);

            if (c == '\\') {
                out.append(' ');
                i += 2;
            } else if (c == '\'') {
                var j = s.indexOf('\'', i + 1);

                out.append("''");
                i = j < 0 ? n : j + 1;
            } else if (c == '"') {
                var j = i + 1;
                var depth = 0;
                var inner = new StringBuilder();

                while (j < n) {
                    var d = s.charAt(j);

                    if (d == '\\') {
                        inner.append(d).append(j + 1 < n ? s.charAt(j + 1) : ' ');
                        j += 2;
                    } else if (d == '$' && j + 1 < n && s.charAt(j + 1) == '(') {
                        depth++;
                        inner.append("$(");
                        j += 2;
                    } else if (d == ')' && depth > 0) {
                        depth--;
                        inner.append(d);
                        j++;
                    } else if (d == '"' && depth == 0) {
                        break;
                    } else {
                        inner.append(d);
                        j++;
                    }
                }
                out.append('"').append(substitutions(inner.toString())).append('"');
                i = j + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String substitutions(String quoted) {
        var out = new StringBuilder();
        int i = 0;

        while (i < quoted.length()) {
            var at = quoted.indexOf("$(", i);

            if (at < 0) {
                var tick = quoted.indexOf('`', i);
                var close = tick < 0 ? -1 : quoted.indexOf('`', tick + 1);

                if (close > 0) {
                    out.append(" ; ").append(sanitize(quoted.substring(tick + 1, close))).append(" ; ");
                    i = close + 1;
                    continue;
                }
                break;
            }
            var depth = 1;
            var j = at + 2;

            while (j < quoted.length() && depth > 0) {
                var d = quoted.charAt(j);

                depth += d == '(' ? 1 : d == ')' ? -1 : 0;
                j++;
            }
            out.append(" ; ").append(sanitize(quoted.substring(at + 2, Math.max(at + 2, j - 1)))).append(" ; ");
            i = j;
        }
        return out.toString();
    }

    // ---- python --------------------------------------------------------------------------------------------------------------

    static List<String> pythonSites(String text) {
        var found = new ArrayList<String>();
        var stripped = blankDocstrings(text);
        var lines = stripped.split("\n", -1);

        for (int i = 0; i < lines.length; i++) {
            var line = lines[i];
            var code = line.replaceAll("\\s#.*$", "");

            if (code.stripLeading().startsWith("#") || code.isBlank()) {
                continue;
            }
            var kind = pythonKind(code);

            if (kind != null) {
                found.add((i + 1) + ": " + kind + ": " + line.strip());
            }
        }
        return found;
    }

    private static String pythonKind(String code) {
        if ((on("py-open") && PY_OPEN.matcher(code).find()) || (on("py-os") && PY_OS_WRITE.matcher(code).find())
            || (on("py-probe") && PY_PATH_PROBE.matcher(code).find()) || (on("py-modules") && PY_MODULES.matcher(code).find())) {
            return "direct file operation";
        }
        if ((on("py-subprocess") && PY_SUBPROCESS_TOOL.matcher(code).find()) || (on("py-shell") && PY_SHELL.matcher(code).find())) {
            return "subprocess of a writer or host reader";
        }
        var assign = PY_ROOT_IO_ASSIGN.matcher(code);

        if (on("py-root-io-assign") && assign.find() && !assign.group(1).contains("__file__")) {
            return "ROOT_IO not derived from the script's own location";
        }
        return null;
    }

    private static String blankDocstrings(String text) {
        var out = new StringBuilder();
        var m = Pattern.compile("(\"\"\"|''')(.*?)\\1", Pattern.DOTALL).matcher(text);
        int last = 0;

        while (m.find()) {
            out.append(text, last, m.start()).append("\"\"").append("\n".repeat((int) m.group().chars().filter(ch -> ch == '\n').count()));
            last = m.end();
        }
        return out.append(text.substring(last)).toString();
    }
}
