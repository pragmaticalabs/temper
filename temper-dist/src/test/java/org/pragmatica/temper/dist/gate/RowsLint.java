package org.pragmatica.temper.dist.gate;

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
/// break by itself: key set, field shape, act shape, the gate template's tokens, the placeholder set, and the rows the stages name.
final class RowsLint {
    static final List<String> HOSTS = List.of("cloudbb-10", "bigboy", "cloudbb-9");

    static final List<String> STAGES = List.of("S0A", "S0", "S1", "S2", "S3", "S3A", "S4", "S5", "S6", "S7", "S8");

    static final Set<String> KINDS = Set.of("confined", "capped", "reaching", "read");
    static final Set<String> SYS = Set.of("act", "read", "-");
    static final Set<String> HOLE_TYPES = Set.of("cid", "pid", "start", "ts", "bytes", "sha256");
    static final Set<String> PLACEHOLDERS = Set.of("<T>", "<A>", "<D>");
    // C-S1: a row's stages, uses and (stage, host) pairs are derived from host-steps.rows; the rows file may not carry them.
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
                                                   new ReadAct("/usr/local/lib/temper-gate/drift-read", false));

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
                                                    "unseed");

    static List<String> droppedIds(String text) {
        var errs = new ArrayList<String>();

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
            } else if (forbidden.contains(key)) {
                errs.add("key '" + key + "' is derived from host-steps.rows, not written in the file: " + line);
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

        errs.addAll(placeholders(text));
        errs.addAll(droppedIds(text));
        if (seen.isEmpty()) {
            errs.add("no rows");
        }

        return errs;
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
    /// set is a fourth placeholder nobody substitutes, and a set member that no line mentions is a placeholder the file lost.
    static List<String> placeholders(String text) {
        var errs = new ArrayList<String>();
        var found = new LinkedHashSet<String>();

        for (var line : text.split("\n")) {
            var m = ANY_PLACEHOLDER.matcher(line);

            while (m.find()) {
                found.add(m.group());
                if (!PLACEHOLDERS.contains(m.group())) {
                    errs.add("placeholder " + m.group() + " is not one of <T>, <A>, <D>: " + line.strip());
                }
            }
        }

        if (!found.containsAll(PLACEHOLDERS)) {
            errs.add("placeholders found " + found + ", want all of " + PLACEHOLDERS);
        }

        return errs;
    }

    // ---- entry-points.rows ----
    record Entries(Map<String, String[]> firstActs, Map<String, String[]> maps, List<Block> entries) {}

    static Entries entries(String text, List<String> errs) {
        var first = new LinkedHashMap<String, String[]>();
        var maps = new LinkedHashMap<String, String[]>();
        var kept = new StringBuilder();

        for (var line : text.split("\n", -1)) {
            if (line.startsWith("first-act: ")) {
                var f = fields(line.substring(11));

                if (f.length != 5 || first.put(f[0], f) != null) {
                    errs.add("first-act wants 5 fields and one line per host: " + line);
                }
            } else if (line.startsWith("map: ")) {
                var f = fields(line.substring(5));

                if (f.length != 3 || f[1].split(" ").length != 2 || f[2].split(" ").length != 2 || maps.put(f[0], f) != null) {
                    errs.add("map wants 'block | alias uid | alias uid' and one line per block: " + line);
                }
            } else {
                kept.append(line).append('\n');
            }
        }

        return new Entries(first,
                           maps,
                           blocks(kept.toString(), errs, ENTRY_KEYS, Set.of()));
    }

    private static String[] fields(String value) {
        return Arrays.stream(value.split(" \\| ", -1))
                     .map(String::strip)
                     .toArray(String[]::new);
    }

    static List<String> entryPoints(String text) {
        var errs = new ArrayList<String>();
        var e = entries(text, errs);

        if (!new LinkedHashSet<>(e.firstActs().keySet()).equals(new LinkedHashSet<>(HOSTS))) {
            errs.add("first-act hosts " + e.firstActs().keySet() + " are not " + HOSTS);
        }

        if (!e.maps().keySet().equals(e.firstActs().keySet())) {
            errs.add("map blocks " + e.maps().keySet() + " are not the first-act hosts " + e.firstActs().keySet());
        }

        e.firstActs().values().forEach(f -> stage(f[1], "first-act " + f[0], errs));
        var seen = new LinkedHashSet<String>();

        for (var entry : e.entries()) {
            entry(entry.keys(), e.firstActs(), seen, errs);
        }

        errs.addAll(placeholders(text));
        errs.addAll(droppedIds(text));

        return errs;
    }

    private static void entry(Map<String, String> k, Map<String, String[]> first, Set<String> seen, List<String> errs) {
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
            fromStage(id, part.strip(), first, errs);
        }
    }

    /// An entry point's `hosts:` part, `<host> from <stage>`.
    record HostFrom(String host, String stage) {
        static HostFrom parse(String part) {
            var at = part.indexOf(" from ");

            return new HostFrom(at < 0
                                ? part
                                : part.substring(0, at),
                                at < 0
                                ? ""
                                : part.substring(at + 6).strip());
        }
    }

    private static void fromStage(String id, String part, Map<String, String[]> first, List<String> errs) {
        var parsed = HostFrom.parse(part);
        var host = parsed.host();
        var stage = parsed.stage();

        if (!first.containsKey(host) || !STAGES.contains(stage)) {
            errs.add("entry " + id + ": '" + part + "' is not '<host> from <stage>'");
        } else if (STAGES.indexOf(stage) < STAGES.indexOf(first.get(host) [1])) {
            errs.add("entry " + id + ": " + host + " from " + stage + ", before the host's first act (S-1)");
        }
    }

    private static void stage(String stage, String what, List<String> errs) {
        if (!STAGES.contains(stage)) {
            errs.add(what + ": unknown stage '" + stage + "'");
        }
    }

    // ---- hosts.map ----
    /// `hosts.map`, generated from `entry-points.rows`' `map:` lines: one line per block, `<block> <v2 alias> <v2 id -un>` (the login from
    /// the host's first act; C-R2, C-E1). The v1-era login of the `map:` line is not carried (bigbang-plan.md §2, G3).
    static String hostsMap(String entryText) {
        var out = new StringBuilder();

        for (var m : entries(entryText, new ArrayList<>()).maps().values()) {
            out.append(m[0]).append(' ').append(m[2]).append('\n');
        }

        return out.toString();
    }

    /// The lint of `hosts.map` against `entry-points.rows`: exactly `<block> <v2 alias> <v2 id -un>` per block, and the v2 login of that
    /// block's `map:` line. A v1 column is named: a fifth/fourth field, the v1 alias, the v1 uid.
    static List<String> hostsMapLint(String mapText, String entryText) {
        var errs = new ArrayList<String>();
        var maps = entries(entryText, new ArrayList<>()).maps();
        var seen = new LinkedHashSet<String>();

        for (var line : mapText.split("\n", -1)) {
            if (!line.isEmpty()) {
                hostsMapLine(line, maps, seen, errs);
            }
        }

        if (!seen.equals(maps.keySet())) {
            errs.add("hosts.map blocks " + seen + " are not the entry points' map blocks " + maps.keySet());
        }

        return errs;
    }

    private static void hostsMapLine(String line, Map<String, String[]> maps, Set<String> seen, List<String> errs) {
        var f = line.split(" ", -1);

        if (f.length != 3) {
            errs.add("hosts.map line wants 3 fields '<block> <v2 alias> <v2 uid>' (no v1 column): " + line);
        } else if (!maps.containsKey(f[0]) || !seen.add(f[0])) {
            errs.add("hosts.map block " + f[0] + " is unknown or repeated: " + line);
        } else {
            var v1 = maps.get(f[0])[1].split(" ");
            var v2 = maps.get(f[0])[2].split(" ");

            if (f[1].equals(v1[0]) && !f[1].equals(v2[0])) {
                errs.add("hosts.map carries the v1 alias " + f[1] + ": " + line);
            } else if (f[2].equals(v1[1]) && !f[2].equals(v2[1])) {
                errs.add("hosts.map carries the v1 uid " + f[2] + ": " + line);
            } else if (!f[1].equals(v2[0]) || !f[2].equals(v2[1])) {
                errs.add("hosts.map line is not the login of the entry point's map line (" + String.join(" ", v2) + "): " + line);
            }
        }
    }

    // ---- the rows the stages name ----
    /// `stage row` lines (the generated blocks of the frozen stage files, as `stage-rows.txt`): every named row is a row of the file,
    /// every row of the file is named by a stage (C-S1: a row no step runs is a row nothing exercises).
    static List<String> stageRows(String rowsText, String stageRows) {
        var errs = new ArrayList<String>();
        var ids = new LinkedHashSet<String>();

        for (var row : blocks(rowsText, new ArrayList<>(), ROW_KEYS, DERIVED)) {
            ids.add(row.keys().getOrDefault("id", "?"));
        }

        var named = new LinkedHashSet<String>();

        for (var line : stageRows.split("\n")) {
            if (line.isBlank()) {
                continue;
            }

            var f = line.strip().split(" ");

            if (f.length != 2 || !STAGES.contains(f[0])) {
                errs.add("stage-rows line is not '<stage> <row>': " + line);
            } else if (!ids.contains(f[1])) {
                errs.add("stage " + f[0] + " names row " + f[1] + ", which the rows file does not have");
            } else {
                named.add(f[1]);
            }
        }

        ids.stream().filter(id -> !named.contains(id)).forEach(id -> errs.add("row " + id + " is named by no stage"));

        return errs;
    }

    // ---- host-steps.rows, and the joins over it (gen-views.py join_errors, check) ----
    /// One line of `host-steps.rows`: `step: <stage> | <host> | <when> | <step> | <row id | V<n>>`.
    record Step(String stage, String host, String when, String step, String ref) {}

    private static final Pattern TABLE_V = Pattern.compile("V[1-9][0-9]?");
    private static final Pattern STEP_NUMBER = Pattern.compile("[0-9]+(\\.[0-9]+)*");

    /// The parse layer of the step table: every other check below runs on the `Step` list.
    static List<Step> steps(String text, List<String> errs) {
        var out = new ArrayList<Step>();

        for (var line : text.split("\n", -1)) {
            if (line.startsWith("step: ")) {
                var f = Arrays.stream(line.substring(6).split(" \\| ", -1)).map(String::strip).toArray(String[]::new);

                if (f.length == 5) {
                    out.add(new Step(f[0], f[1], f[2], f[3], f[4]));
                } else {
                    errs.add("host-steps.rows: " + f.length + " fields, want 5: " + line);
                }
            } else if (!line.isBlank() && !line.startsWith("#")) {
                errs.add("host-steps.rows: not a step line: " + line);
            }
        }

        return out;
    }

    /// The `stage row` lines the stages name, derived from the step table (every step whose ref is a row, not a Table V act), in
    /// first-seen order, one line per pair (F6: derived, not kept as a second file).
    static String stageRowLines(String stepsText) {
        var out = new LinkedHashSet<String>();

        for (var step : steps(stepsText, new ArrayList<>())) {
            if (!TABLE_V.matcher(step.ref()).matches()) {
                out.add(step.stage() + " " + step.ref());
            }
        }

        return out.isEmpty()
               ? ""
               : String.join("\n", out) + "\n";
    }

    /// S-1, C-E1, R12-4 and C-S1 over the step table (F5): the frozen generator's `join_errors` and the step half of its `check`.
    static List<String> joins(String rowsText, String stepsText, String entryText) {
        var errs = new ArrayList<String>();
        var steps = steps(stepsText, errs);
        var byId = new LinkedHashMap<String, Block>();

        blocks(rowsText, new ArrayList<>(), ROW_KEYS, DERIVED).forEach(b -> byId.putIfAbsent(b.keys().getOrDefault("id", "?"), b));
        var entries = entries(entryText, new ArrayList<>());

        for (var step : steps) {
            step(step, byId, entries, errs);
        }

        errs.addAll(droppedIds(stepsText));

        for (var id : byId.keySet()) {
            if (steps.stream().noneMatch(s -> s.ref().equals(id))) {
                errs.add(id + ": no step in host-steps.rows runs the row (C-S1)");
            }
        }

        return errs;
    }

    private static void step(Step step, Map<String, Block> byId, Entries entries, List<String> errs) {
        var tag = "step " + step.stage() + ":" + step.host() + ":" + step.when() + ":" + step.step() + " (" + step.ref() + ")";

        if (!HOSTS.contains(step.host())) {
            errs.add(tag + ": unknown host");
        } else if (!STAGES.contains(step.stage())) {
            errs.add(tag + ": unknown stage");
        } else {
            place(step, tag, byId, entries, errs);
        }
    }

    private static void place(Step step, String tag, Map<String, Block> byId, Entries entries, List<String> errs) {
        var first = entries.firstActs().get(step.host());
        var where = first == null
                    ? "host has no first act"
                    : side(step, first);

        if (!List.of("before", "after", "at").contains(where)) {
            errs.add(tag + ": " + where);
        } else if (where.equals("at")) {
            errs.add(tag + ": at " + step.host() + "'s first act itself (" + first[1] + ", " + first[2] + "): a step is before it (Table V) or after it (a row)");
        } else if (TABLE_V.matcher(step.ref()).matches()) {
            if (where.equals("after")) {
                errs.add(tag + ": a Table V act after " + step.host() + "'s first act (" + first[1] + ", " + first[2] + "): a row, not a v1-era act (S-1)");
            }
        } else {
            rowStep(step, tag, where, first, byId.get(step.ref()), entries, errs);
        }
    }

    private static void rowStep(Step step, String tag, String where, String[] first, Block row, Entries entries, List<String> errs) {
        if (row == null) {
            errs.add(tag + ": names no row and no Table V id");
        } else if (where.equals("before")) {
            errs.add(tag + ": before " + step.host() + "'s first act (" + first[1] + ", " + first[2] + "): a v1-era act, not a row (S-1)");
        } else if (!hostList(row.keys().get("hosts")).contains(step.host())) {
            errs.add(tag + ": host " + step.host() + " is outside row " + step.ref() + "'s hosts (" + row.keys().get("hosts") + ") (R12-4)");
        } else {
            entryPoint(step, tag, row.acts().stream().anyMatch(a -> Act.parse(a).mode().equals("gate")), entries, errs);
        }
    }

    private static void entryPoint(Step step, String tag, boolean needsGate, Entries entries, List<String> errs) {
        var live = entries.entries()
                          .stream()
                          .filter(e -> "yes".equals(e.keys().get("steps")) && runsFrom(e, step))
                          .toList();

        if (live.isEmpty()) {
            errs.add(tag + ": no uid-temper entry point runs steps on " + step.host() + " at " + step.stage() + " (C-E1)");
        } else if (needsGate && live.stream().noneMatch(e -> "yes".equals(e.keys().get("gate")))) {
            errs.add(tag + ": no entry point on " + step.host() + " at " + step.stage() + " may reach the gate (C-E1)");
        }
    }

    /// The entry point runs from a stage at or before the step's, on the step's host.
    private static boolean runsFrom(Block entry, Step step) {
        return Arrays.stream(entry.keys().getOrDefault("hosts", "").split(";"))
                     .map(part -> HostFrom.parse(part.strip()))
                     .anyMatch(h -> h.host().equals(step.host()) && STAGES.indexOf(h.stage()) >= 0 && STAGES.indexOf(h.stage()) <= STAGES.indexOf(step.stage()));
    }

    /// `before`, `after` or `at` the host's first act, or the reason the step's place is malformed (C-S1: a step's place, not its row's).
    private static String side(Step step, String[] first) {
        var stage = STAGES.indexOf(step.stage());
        var firstStage = STAGES.indexOf(first[1]);

        if (stage != firstStage) {
            return step.when().equals("-")
                   ? stage < firstStage
                     ? "before"
                     : "after"
                   : "when '" + step.when() + "' outside " + step.host() + "'s first-act stage " + first[1] + " (want -)";
        }

        if (!STEP_NUMBER.matcher(step.when()).matches() || !STEP_NUMBER.matcher(first[2]).matches()) {
            return "when '" + step.when() + "' in " + step.host() + "'s first-act stage " + first[1] + " is not a step number";
        }

        var order = compare(step.when(), first[2]);

        return order < 0
               ? "before"
               : order > 0
                 ? "after"
                 : "at";
    }

    /// Dotted numbers as the generator compares them (tuples of ints: `2.8.1` is after `2.8`).
    private static int compare(String a, String b) {
        var x = Arrays.stream(a.split("\\.")).mapToInt(Integer::parseInt).toArray();
        var y = Arrays.stream(b.split("\\.")).mapToInt(Integer::parseInt).toArray();

        return Arrays.compare(x, y);
    }
}
