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
    private static final Pattern TOKEN_PLACEHOLDER = Pattern.compile("[^{}]*<[TAD]>[^{}]*|\\{unit:[^{}]+}");
    private static final Pattern ANY_PLACEHOLDER = Pattern.compile("<[A-Z][A-Za-z0-9]*>");
    private static final String SHELL_CHARS = "*?[]$`;|&<>";

    /// STUB for the red-first commit: the exemption table the F1 fix fills.
    record Exemption(String chars, String reason) {}

    static final Map<String, Exemption> EXEMPT = Map.of();

    /// STUBS for the red-first commit: the F5 joins and the F6 derivation the fix fills.
    static List<String> joins(String rowsText, String stepsText, String entryText) {
        return List.of();
    }

    static String stageRowLines(String stepsText) {
        return "";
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
    static List<String> rows(String text, Map<String, Exemption> exempt) {
        return rows(text);
    }

    static List<String> rows(String text) {
        var errs = new ArrayList<String>();
        var seen = new LinkedHashSet<String>();

        for (var row : blocks(text, errs, ROW_KEYS, DERIVED)) {
            row(row, seen, errs);
        }

        errs.addAll(placeholders(text));
        if (seen.isEmpty()) {
            errs.add("no rows");
        }

        return errs;
    }

    private static void row(Block row, Set<String> seen, List<String> errs) {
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
        if (!SYS.contains(k.get("sys"))) {
            errs.add(id + ": sys '" + k.get("sys") + "'");
        }

        for (var act : row.acts()) {
            act(id, act, errs);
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
        var list = hosts == null
                   ? List.<String> of()
                   : Arrays.stream(hosts.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();

        if (list.isEmpty() || !HOSTS.containsAll(list)) {
            errs.add(id + ": hosts '" + hosts + "' is not a list of " + String.join(", ", HOSTS));
        }
    }

    private static void kind(String id, Map<String, String> k, List<String> acts, List<String> errs) {
        var kind = k.get("kind");
        var pre = k.getOrDefault("pre", "");

        if (!KINDS.contains(kind)) {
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

        if (!"read".equals(kind) && (pre.isBlank() || pre.equals("-"))) {
            errs.add(id + ": kill-capable row without a precondition");
        }
    }

    private static void act(String id, String act, List<String> errs) {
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

        switch (mode) {
            case "gate" -> {
                template(id, body, errs);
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

    static void template(String id, String template, List<String> errs) {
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
            token(id, token, errs);
        }
    }

    private static void token(String id, String token, List<String> errs) {
        if (token.contains("{") || token.contains("}")) {
            var m = HOLE.matcher(token);

            if (!m.matches()) {
                errs.add(id + ": malformed hole token '" + token + "'");
            } else if (m.group(1).equals("unit")) {
                if (m.group(2) == null) {
                    errs.add(id + ": unit hole without names");
                }
            } else if (!HOLE_TYPES.contains(m.group(1))) {
                errs.add(id + ": unknown hole type '" + m.group(1) + "'");
            }
        }

        if (token.chars().anyMatch(c -> SHELL_CHARS.indexOf(c) >= 0) && !TOKEN_PLACEHOLDER.matcher(token).matches()) {
            errs.add(id + ": token '" + token + "' carries a pattern or shell character");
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

    private static void fromStage(String id, String part, Map<String, String[]> first, List<String> errs) {
        var at = part.indexOf(" from ");
        var host = at < 0
                   ? part
                   : part.substring(0, at);
        var stage = at < 0
                    ? ""
                    : part.substring(at + 6).strip();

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
    /// `hosts.map`, generated from `entry-points.rows`' `map:` lines: one line per block, `<block> <v1 alias> <v1 id -un> <v2 alias>
    /// <v2 id -un>` (the v1-era login, then the login from the host's first act; C-R2, C-E1).
    static String hostsMap(String entryText) {
        var out = new StringBuilder();

        for (var m : entries(entryText, new ArrayList<>()).maps().values()) {
            out.append(m[0]).append(' ').append(m[1]).append(' ').append(m[2]).append('\n');
        }

        return out.toString();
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
}
