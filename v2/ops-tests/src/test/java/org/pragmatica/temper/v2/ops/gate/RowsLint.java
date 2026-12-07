package org.pragmatica.temper.v2.ops.gate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;


/// The lint of the gate's data files (design-v2-r13 §13.4.2 and §13.4.7; S0 G3). Each method returns the findings, empty when clean,
/// so a test can hand it the real file or a mutated copy and read the verdict. The rules mirror the design's `gen-views.py` check on
/// `host-gates.rows` and `entry-points.rows` (the frozen generator the rows were written against), narrowed to what a data file can
/// break by itself: key set, field shape, act shape, the gate template's tokens and the placeholder set.
final class RowsLint {
    static final List<String> HOSTS = List.of("cloudbb-10", "bigboy", "cloudbb-9");

    static final Set<String> KINDS = Set.of("confined", "capped", "reaching", "read");
    static final Set<String> SYS = Set.of("act", "read", "-");
    static final Set<String> HOLE_TYPES = Set.of("cid", "pid", "start", "ts", "bytes", "sha256");
    static final Set<String> PLACEHOLDERS = Set.of("<T>", "<A>", "<D>");
    static final Set<String> ENTRY_PLACEHOLDERS = Set.of("<T>");
    // C-S1: a row's stages, uses and (stage, host) pairs came from the step table, dropped with host-steps.rows; the rows file may not carry them.
    static final Set<String> DERIVED = Set.of("stages", "uses", "at");

    static final List<String> ROW_KEYS = List.of("id",
                                                 "action",
                                                 "hosts",
                                                 "bound",
                                                 "reach",
                                                 "own",
                                                 "kind",
                                                 "pre",
                                                 "privilege",
                                                 "other",
                                                 "enforcer",
                                                 "breaks",
                                                 "sys",
                                                 "red");

    static final List<String> ROW_REQUIRED = List.of("id",
                                                     "action",
                                                     "hosts",
                                                     "reach",
                                                     "own",
                                                     "kind",
                                                     "pre",
                                                     "privilege",
                                                     "enforcer",
                                                     "breaks",
                                                     "sys",
                                                     "red",
                                                     "act");

    static final List<String> ENTRY_KEYS = List.of("id", "what", "hosts", "steps", "gate", "fence", "enforcer", "read");

    private static final Pattern ROW_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]*");
    private static final Pattern HOLE = Pattern.compile("\\{([a-z0-9]+)(?::([^{}\\s]+))?}");
    private static final Pattern PLACEHOLDER = Pattern.compile("<[TAD]>");
    private static final Pattern ANY_PLACEHOLDER = Pattern.compile("<[A-Z][A-Za-z0-9]*>");
    private static final String SHELL_CHARS = "*?[]$`;|&<>";
    private static final String SUBSTITUTED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._/-";

    /// F1: the characters, beyond `[A-Za-z0-9._/-]`, that a row's substituted tokens may carry, and why. ONE table, by row id: a row not
    /// on it may carry nothing a substitution cannot produce. Every entry is pinned used (`RowsLintTest`: removing it turns exactly that row red).
    record Exemption(String chars, String reason) {}

    static final Map<String, Exemption> EXEMPT = Map.of("sys-own",
                                                        new Exemption("@:",
                                                                      "the fixture image reference `busybox@sha256:<D>` (host-gates.rows:15, `<D>` is the pinned fixture image digest): `@` and `:` are the reference's own separators"),
                                                        "v2-party-restart",
                                                        new Exemption("@",
                                                                      "the systemd template instance `user@<T>.service` (design-v2-r13.md:74, :98: uid temper's user manager)"),
                                                        "tunnel-stop",
                                                        new Exemption("@",
                                                                      "the systemd template instances `temper-tunnel@<host>.service` (design-v2-r13.md:352, :961-962)"));

    /// F2, the act table's kind column: the acts a `kind: read` row may carry, each a gate template's tokens (`open`: more arguments may
    /// follow the prefix). An act not listed is not a read act. GUESS: the frozen design has no per-act kind column (report-vg3 names
    /// "a typed allow-list of read programs and verbs"); this is that list, from the four read rows' five acts, host-gates.rows:344,
    /// :345, :360, :543, :558. Settles with: the Architect's own act table.
    record ReadAct(String tokens, boolean open) {}

    static final List<ReadAct> READ_ACTS = List.of(new ReadAct("/usr/bin/docker -H unix:///var/run/docker.sock events", true),
                                                   new ReadAct("/usr/local/lib/temper-v2/gate/lib/drift-read", false));

    /// BB3 (bigbang-plan.md §1, C-BB-PLAN §5.3): the ten rows dropped from the gate's data. The lint refuses each as a whole token in any
    /// of the three rows files, comments and prose included (a row's id, a step's last field, a surviving row's text).
    static final List<String> DROPPED_IDS = List.of("sockwatch-stop",
                                                    "aether-terminate",
                                                    "v1-closed-read",
                                                    "controller-hosts-read",
                                                    "v1-controller-restart",
                                                    "kiln-stop",
                                                    "temper-pg-recreate",
                                                    "s3a-rollback",
                                                    "temperd-stop",
                                                    "unseed",
                                                    "controller-deploy");

    /// C-V2-LAYOUT-B: `seed-host` is a root provisioning act (home: /usr/local/lib/temper-v2/provision/seed-host), not a gate row: its ROW is
    /// refused by id. The word itself is still the script's name in other rows' prose and acts, so this is not a whole-token ban.
    static final List<String> DROPPED_ROW_IDS = List.of("seed-host");

    static List<String> droppedIds(String text) {
        var errs = new ArrayList<String>();

        for (var id : DROPPED_ROW_IDS) {
            if (text.lines().anyMatch(l -> l.equals("id: " + id))) {
                errs.add("dropped row id " + id + " (C-V2-LAYOUT-B)");
            }
        }

        for (var id : DROPPED_IDS) {
            if (Pattern.compile("(?<![A-Za-z0-9_-])" + Pattern.quote(id) + "(?![A-Za-z0-9_-])").matcher(text).find()) {
                errs.add("dropped id " + id + " appears (bigbang-plan.md §1; C-BB-PLAN §5.3)");
            }
        }

        return errs;
    }

    private RowsLint() {}

    /// A block: single-valued keys in file order, and the act lines (a row may carry several).
    record Block(Map<String, String> keys, List<String> acts) {}

    static List<Block> blocks(String text, List<String> errs, List<String> allowed, Set<String> forbidden) {
        var out = new ArrayList<Block>();
        var keys = new LinkedHashMap<String, String>();
        var acts = new ArrayList<String>();

        for (var line : text.split("\n", -1)) {
            if (line.startsWith("#")) {
                continue;
            }

            if (line.isBlank()) {
                flush(out, keys, acts);
                continue;
            }

            var at = line.indexOf(": ");
            var key = at < 0
                      ? line
                      : line.substring(0, at);
            var value = at < 0
                        ? ""
                        : line.substring(at + 2).strip();

            if (key.equals("act")) {
                acts.add(value);
            } else if (key.equals("step")) {
                errs.add("step line is dropped (C-V2-TIERS E4: the when numbering went with host-steps.rows): " + line);
            } else if (forbidden.contains(key)) {
                errs.add("key '" + key + "' is derived from the dropped step table (host-steps.rows), not written in the file: " + line);
            } else if (!allowed.contains(key)) {
                errs.add("unknown key '" + key + "' in line: " + line);
            } else if (keys.putIfAbsent(key, value) != null) {
                errs.add("duplicate key '" + key + "' in block " + keys.getOrDefault("id", "?"));
            }
        }

        flush(out, keys, acts);

        return out;
    }

    private static void flush(List<Block> out, Map<String, String> keys, List<String> acts) {
        if (!keys.isEmpty() || !acts.isEmpty()) {
            out.add(new Block(new LinkedHashMap<>(keys), List.copyOf(acts)));
            keys.clear();
            acts.clear();
        }
    }

    // ---- host-gates.rows ----
    static List<String> rows(String text) {
        return rows(text, EXEMPT);
    }

    static List<String> rows(String text, Map<String, Exemption> exempt) {
        var errs = new ArrayList<String>();
        var seen = new LinkedHashSet<String>();

        for (var row : blocks(text, errs, ROW_KEYS, DERIVED)) {
            row(row, seen, exempt, errs);
        }

        errs.addAll(placeholders(text, PLACEHOLDERS));
        errs.addAll(droppedIds(text));
        errs.addAll(paths(text));
        if (seen.isEmpty()) {
            errs.add("no rows");
        }

        return errs;
    }

    /// C-V2-LAYOUT-A: the installed layout mirrors ops/v2 under ONE root-owned prefix. Every absolute path in a live gate act's template is a
    /// system program on the allow list or under [#TEMPER_PREFIX] (no `..`), and the superseded `/usr/local/lib/temper-gate` appears nowhere in
    /// the file, prose included. `unix:///...` is a socket URL, not a path (it does not start with `/`).
    static final String TEMPER_PREFIX = "/usr/local/lib/temper-v2/";
    static final String SUPERSEDED = "/usr/local/lib/temper-gate";
    static final Set<String> SYSTEM_PROGRAMS = Set.of("/usr/bin/docker", "/usr/bin/systemctl", "/usr/bin/systemd-run");

    static List<String> paths(String text) {
        var errs = new ArrayList<String>();
        var lines = text.split("\n", -1);

        for (var i = 0; i < lines.length; i++) {
            var line = lines[i];

            if (line.contains(SUPERSEDED)) {
                errs.add("paths: line " + (i + 1) + " names the superseded " + SUPERSEDED);
            }

            if (line.startsWith("act: ")) {
                for (var path : pathsOf(Act.parse(line.substring("act: ".length())).body())) {
                    if (!ownedPath(path)) {
                        errs.add("paths: line " + (i + 1) + " " + path + " is not under " + TEMPER_PREFIX + " and not a system program");
                    }
                }
            }
        }

        return errs;
    }

    /// C-V245-R1 F3: every path an act's body names, in any act mode (a `confined` act's prose included), wherever it sits in a token: the token itself
    /// or the part after any `=` (`--opt=/x`), behind backticks, quotes or a parenthesis, before a trailing mark (not a `.`: a trailing `..` is a path segment). A path is a `/` followed
    /// by a name (a lone `/` is prose), and not a URL's (`unix:///...` does not start with it).
    static List<String> pathsOf(String body) {
        var out = new ArrayList<String>();

        for (var token : body.split("\\s+")) {
            for (var part : token.split("=", -1)) {
                var path = PATH_EDGE.matcher(part).replaceAll("");

                if (path.startsWith("/") && path.length() > 1) {
                    out.add(path);
                }
            }
        }

        return out;
    }

    private static final Pattern PATH_EDGE = Pattern.compile("^[`'\"(\\[]+|[`'\")\\],;:]+$");

    private static boolean ownedPath(String path) {
        return SYSTEM_PROGRAMS.contains(path) || path.startsWith(TEMPER_PREFIX) && path.length() > TEMPER_PREFIX.length() && !path.contains("..");
    }

    private static void row(Block row, Set<String> seen, Map<String, Exemption> exempt, List<String> errs) {
        var k = row.keys();
        var id = k.getOrDefault("id", "?");

        for (var key : ROW_REQUIRED) {
            if (!key.equals("act") && !k.containsKey(key)) {
                errs.add(id + ": missing " + key);
            }
        }

        if (row.acts().isEmpty()) {
            errs.add(id + ": missing act");
        }

        if (!ROW_ID.matcher(id).matches()) {
            errs.add(id + ": id is not a row id");
        } else if (!seen.add(id)) {
            errs.add(id + ": duplicate id");
        }

        hostsOf(id, k.get("hosts"), errs);
        kind(id, k, row.acts(), errs);
        if (k.get("sys") == null || !SYS.contains(k.get("sys"))) {
            errs.add(id + ": sys '" + k.get("sys") + "'");
        }

        for (var act : row.acts()) {
            act(id, act, exempt, errs);
        }

        var gate = row.acts().stream().anyMatch(a -> a.startsWith("gate "));

        if ("act".equals(k.get("sys")) && !gate) {
            errs.add(id + ": a system-daemon act with no gate act");
        }

        var bytes = row.acts().stream().anyMatch(a -> a.startsWith("gate ") && a.contains("{bytes}"));

        if (bytes && !k.containsKey("bound")) {
            errs.add(id + ": a {bytes} hole with no row-declared bound (R10-10)");
        }
    }

    private static void hostsOf(String id, String hosts, List<String> errs) {
        var list = hostList(hosts);

        if (list.isEmpty() || !HOSTS.containsAll(list)) {
            errs.add(id + ": hosts '" + hosts + "' is not a list of " + String.join(", ", HOSTS));
        }
    }

    private static List<String> hostList(String hosts) {
        return hosts == null
               ? List.of()
               : Arrays.stream(hosts.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static void kind(String id, Map<String, String> k, List<String> acts, List<String> errs) {
        var kind = k.get("kind");
        var pre = k.getOrDefault("pre", "");

        if (kind == null || !KINDS.contains(kind)) {
            errs.add(id + ": kind '" + kind + "'");
        }

        if ("reaching".equals(kind)) {
            if (!pre.contains("N(a)")) {
                errs.add(id + ": reaching row without N(a)");
            }

            if (!pre.contains("Standing(") && !pre.contains("keep-killable")) {
                errs.add(id + ": reaching row whose N(a) does not subtract Standing(h) (C-A2)");
            }

            if (acts.stream().noneMatch(a -> a.startsWith("gate "))) {
                errs.add(id + ": reaching row with no gate act");
            }
        }

        var readOnly = "read".equals(kind) && acts.stream().allMatch(RowsLint::isReadAct);

        if ("read".equals(kind)) {
            acts.stream().filter(a -> !isReadAct(a)).forEach(a -> errs.add(id + ": a read row's act is not a read act: " + a));
        }

        if (!readOnly && (pre.isBlank() || pre.equals("-"))) {
            errs.add(id + ": kill-capable row without a precondition");
        }
    }

    /// An act line split once: `<mode> <body> | <tail>` (the tail is the target predicate or the boundary).
    record Act(String mode, String body, String tail) {
        static Act parse(String act) {
            var space = act.indexOf(' ');
            var mode = space < 0
                       ? act
                       : act.substring(0, space);
            var rest = space < 0
                       ? ""
                       : act.substring(space + 1);
            var bar = rest.indexOf(" | ");
            var body = (bar < 0
                        ? rest
                        : rest.substring(0, bar)).strip();
            var tail = bar < 0
                       ? ""
                       : rest.substring(bar + 3).strip();

            return new Act(mode, body, tail);
        }
    }

    private static boolean isReadAct(String act) {
        var parsed = Act.parse(act);
        var tokens = String.join(" ", parsed.body().split("\\s+"));

        return parsed.mode().equals("gate") && READ_ACTS.stream().anyMatch(r -> tokens.equals(r.tokens()) || r.open() && tokens.startsWith(r.tokens() + " "));
    }

    private static void act(String id, String act, Map<String, Exemption> exempt, List<String> errs) {
        var parsed = Act.parse(act);
        var mode = parsed.mode();
        var body = parsed.body();
        var tail = parsed.tail();

        switch (mode) {
            case "gate" -> {
                template(id, body, exempt, errs);
                if (!tail.startsWith("target:")) {
                    errs.add(id + ": gate act without a target predicate");
                }
            }
            case "confined" -> {
                if (!tail.startsWith("boundary:")) {
                    errs.add(id + ": confined act without a boundary");
                }
            }
            default -> errs.add(id + ": act mode '" + mode + "'");
        }
    }

    static void template(String id, String template, Map<String, Exemption> exempt, List<String> errs) {
        var tokens = template.isBlank()
                     ? new String[0]
                     : template.split("\\s+");

        if (tokens.length == 0) {
            errs.add(id + ": empty gate template");

            return;
        }

        if (!tokens[0].startsWith("/") && !tokens[0].equals("@signal")) {
            errs.add(id + ": program token '" + tokens[0] + "' is not a literal absolute path or a builtin");
        }

        if (HOLE.matcher(tokens[0]).matches()) {
            errs.add(id + ": a hole in the program position");
        }

        for (var token : tokens) {
            token(id, token, exempt, errs);
        }
    }

    private static void token(String id, String token, Map<String, Exemption> exempt, List<String> errs) {
        var hole = HOLE.matcher(token);
        var holds = false;
        var residue = token;

        if (token.contains("{") || token.contains("}")) {
            holds = hole.matches();
            residue = "";

            if (!holds) {
                errs.add(id + ": malformed hole token '" + token + "'");
            } else if (hole.group(1).equals("unit")) {
                residue = unitNames(id, hole.group(2), errs);
            } else if (!HOLE_TYPES.contains(hole.group(1))) {
                errs.add(id + ": unknown hole type '" + hole.group(1) + "'");
            } else if (hole.group(2) != null) {
                residue = hole.group(2);
            }
        } else if (PLACEHOLDER.matcher(token).find()) {
            holds = true;
            residue = PLACEHOLDER.matcher(token).replaceAll("");
        }

        charset(id, token, residue, holds, exempt.get(id), errs);
    }

    /// What is left of a unit hole once its `<T>`/`<A>`/`<D>` and the `|` between names are taken out: a name is never empty, and the
    /// characters of the names are what [#charset] judges.
    private static String unitNames(String id, String names, List<String> errs) {
        if (names == null) {
            errs.add(id + ": unit hole without names");

            return "";
        }

        if (Arrays.stream(names.split("\\|", -1)).anyMatch(String::isEmpty)) {
            errs.add(id + ": unit hole with an empty name");
        }

        return PLACEHOLDER.matcher(names.replace("|", "")).replaceAll("");
    }

    /// A token that holds a hole or a placeholder admits only the characters a substitution can produce (`SUBSTITUTED`) plus the row's
    /// exemption; any other token only refuses the glob and shell characters.
    private static void charset(String id, String token, String residue, boolean holds, Exemption exemption, List<String> errs) {
        var extra = exemption == null
                    ? ""
                    : exemption.chars();
        var bad = residue.chars()
                         .filter(c -> holds
                                      ? SUBSTITUTED.indexOf(c) < 0 && extra.indexOf(c) < 0
                                      : SHELL_CHARS.indexOf(c) >= 0)
                         .toArray();

        if (Arrays.stream(bad).anyMatch(c -> SHELL_CHARS.indexOf(c) >= 0)) {
            errs.add(id + ": token '" + token + "' carries a pattern or shell character");
        } else if (bad.length > 0) {
            errs.add(id + ": token '" + token + "' carries a character a substitution cannot produce");
        }
    }

    /// The substituted set is exactly `<T>`, `<A>`, `<D>` (the installer, G5, fills them): an upper-case angle token outside the
    /// set is a fourth placeholder nobody substitutes, and a required member that no line mentions is a placeholder the file lost
    /// (host-gates.rows requires all three; entry-points.rows carries `<T>` only, its `<A>` and `<D>` lived in the dropped first-act lines, and
    /// refuses the other two: C-V224-R1 item 2, G5).
    static List<String> placeholders(String text, Set<String> required) {
        var errs = new ArrayList<String>();
        var found = new LinkedHashSet<String>();

        for (var line : text.split("\n")) {
            var m = ANY_PLACEHOLDER.matcher(line);

            while (m.find()) {
                found.add(m.group());
                if (!PLACEHOLDERS.contains(m.group())) {
                    errs.add("placeholder " + m.group() + " is not one of <T>, <A>, <D>: " + line.strip());
                } else if (!required.contains(m.group())) {
                    errs.add("placeholder " + m.group() + " is outside this file's set " + required + " (G5): " + line.strip());
                }
            }
        }

        if (!found.containsAll(required)) {
            errs.add("placeholders found " + found + ", want all of " + required);
        }

        return errs;
    }

    // ---- entry-points.rows ----
    static List<Block> entries(String text, List<String> errs) {
        var kept = new StringBuilder();

        for (var line : text.split("\n", -1)) {
            if (line.startsWith("first-act: ")) {
                errs.add("first-act line is dropped (C-V2-TIERS E4: a host's install act precedes every v2 act on it): " + line);
            } else {
                kept.append(line).append('\n');
            }
        }

        return blocks(kept.toString(), errs, ENTRY_KEYS, Set.of());
    }

    static List<String> entryPoints(String text) {
        var errs = new ArrayList<String>();
        var seen = new LinkedHashSet<String>();

        for (var entry : entries(text, errs)) {
            entry(entry.keys(), seen, errs);
        }

        errs.addAll(placeholders(text, ENTRY_PLACEHOLDERS));
        errs.addAll(droppedIds(text));

        return errs;
    }

    private static void entry(Map<String, String> k, Set<String> seen, List<String> errs) {
        var id = k.getOrDefault("id", "?");

        for (var key : ENTRY_KEYS) {
            if (!k.containsKey(key)) {
                errs.add("entry " + id + ": missing " + key);
            }
        }

        if (!seen.add(id)) {
            errs.add("entry " + id + ": duplicate id");
        }

        for (var key : List.of("steps", "gate")) {
            if (!Set.of("yes", "no").contains(k.get(key))) {
                errs.add("entry " + id + ": " + key + " '" + k.get(key) + "' is not yes|no");
            }
        }

        if ("yes".equals(k.get("gate")) && !"yes".equals(k.get("steps"))) {
            errs.add("entry " + id + ": gate yes but runs no step");
        }

        for (var part : k.getOrDefault("hosts", "").split(";")) {
            host(id, part.strip(), errs);
        }
    }

    /// An entry point's `hosts:` part is a host name; the `<host> from <stage>` form went with the stage vocabulary (E4).
    private static void host(String id, String part, List<String> errs) {
        if (part.contains(" from ")) {
            errs.add("entry " + id + ": '" + part + "': from-stage is dropped (C-V2-TIERS E4), a hosts part is a host name");
        } else if (!HOSTS.contains(part)) {
            errs.add("entry " + id + ": '" + part + "' is not one of " + HOSTS);
        }
    }
}
