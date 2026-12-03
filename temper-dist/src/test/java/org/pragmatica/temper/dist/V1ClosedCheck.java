package org.pragmatica.temper.dist;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/// The checker of a V11 transcript (frozen/design-v2-r13j/stages/S0A.md, `V1ClosedCheck`; design §13.2.3, C-J4.3's order): the reader at its recorded md5, and per
/// reader mode every arm first, then ONE clean read, then ONE census listing. It reads a transcript, never a host. Findings are
/// returned (empty = green); the checker never stops at the first.
///
/// The transcript format is this class's own (frozen/design-v2-r13j/stages/S0A.md fixes the order, not the bytes: a guess, marked): lines of
///
///     reader-md5 <md5>                    the md5 of the reader the owner ran
///     mode drain|closed                   starts a mode
///     arm <id> names <line>               a gate arm: the next `|` lines are the read taken after the arm, before its restore;
///                                         <line> is the gate line that must then read not closed
///     carm <id> lists <text>              a census arm: its read leaves every gate line closed and a census line holds <text>
///     restore <id>                        the arm's own restore
///     clean                               the ONE clean read of the mode (its `|` lines)
///     census                              the ONE census listing of the mode (its `|` lines)
///     | <reader line>                     one reader output line of the block above
final class V1ClosedCheck {
    static final Map<String, List<String>> CLOSED = Map.of("drain", List.of("lock closed", "drain.queue empty", "drain.units empty"),
                                                            "closed", List.of("marker closed", "identity closed"));
    static final Map<String, List<String>> ARMS = Map.of("drain",
                                                         List.of("lock", "drain.queue", "drain.units", "n13", "census-sleep", "census-unit", "census-container", "census-zombie"),
                                                         "closed",
                                                         List.of("marker", "identity-shell", "identity-expire", "identity-keys", "identity-linger", "identity-process", "identity-unit"));

    private record Block(String kind, String id, String text, String mode, List<String> lines, int at) {}

    static List<String> check(String transcript, String recordedMd5) {
        var findings = new ArrayList<String>();
        var blocks = new ArrayList<Block>();
        var modes = new ArrayList<String>();
        var restored = new ArrayList<String>();
        String md5 = null;
        String mode = null;
        Block open = null;
        var n = 0;

        for (var raw : transcript.split("\n", -1)) {
            n++;
            var l = raw.stripTrailing();

            if (l.startsWith("| ") || l.equals("|")) {
                if (open == null) {
                    findings.add("line " + n + ": a reader line outside any block");
                } else {
                    open.lines().add(l.length() > 2 ? l.substring(2) : "");
                }

                continue;
            }

            var f = l.split(" ", 4);

            switch (f[0]) {
                case "reader-md5" -> md5 = f.length > 1 ? f[1] : "";
                case "mode" -> {
                    mode = f.length > 1 ? f[1] : "";
                    modes.add(mode);
                    open = null;
                }
                case "arm", "carm" -> {
                    open = new Block(f[0], f.length > 1 ? f[1] : "", f.length > 3 ? f[3] : "", mode, new ArrayList<>(), n);
                    blocks.add(open);
                }
                case "restore" -> restored.add(mode + "/" + (f.length > 1 ? f[1] : ""));
                case "clean", "census" -> {
                    open = new Block(f[0], "", "", mode, new ArrayList<>(), n);
                    blocks.add(open);
                }
                case "" -> {
                }
                default -> findings.add("line " + n + ": unknown line '" + l + "'");
            }
        }

        if (md5 == null || !md5.equals(recordedMd5)) {
            findings.add("reader md5 " + md5 + " is not the recorded " + recordedMd5);
        }

        for (var m : List.of("drain", "closed")) {
            if (!modes.contains(m)) {
                findings.add("mode " + m + ": absent");
                continue;
            }

            checkMode(m, blocks.stream().filter(b -> m.equals(b.mode())).toList(), restored, findings);
        }

        return findings;
    }

    private static void checkMode(String m, List<Block> blocks, List<String> restored, List<String> findings) {
        var closed = CLOSED.get(m);
        var clean = blocks.stream().filter(b -> b.kind().equals("clean")).toList();
        var census = blocks.stream().filter(b -> b.kind().equals("census")).toList();

        if (clean.size() != 1) {
            findings.add("mode " + m + ": " + clean.size() + " clean reads (one, and nothing is re-taken: the gate keeps no baseline)");
        }

        if (census.size() != 1) {
            findings.add("mode " + m + ": " + census.size() + " census listings (one)");
        }

        var cleanAt = clean.isEmpty() ? Integer.MAX_VALUE : clean.get(0).at();

        for (var c : clean) {
            if (!gate(c).equals(closed)) {
                findings.add("mode " + m + ": the clean read is not exactly " + closed + ": " + gate(c));
            }
        }

        for (var c : census) {
            if (c.at() < cleanAt) {
                findings.add("mode " + m + ": the census listing precedes the clean read");
            }
        }

        for (var want : ARMS.get(m)) {
            if (blocks.stream().noneMatch(b -> b.id().equals(want) && (b.kind().equals("arm") || b.kind().equals("carm")))) {
                findings.add("mode " + m + ": arm " + want + " missing");
            }
        }

        for (var b : blocks) {
            if (!b.kind().equals("arm") && !b.kind().equals("carm")) {
                continue;
            }

            var who = "mode " + m + ": arm " + b.id();

            if (b.at() > cleanAt) {
                findings.add(who + " runs after the clean read (P18)");
            }

            if (!restored.contains(m + "/" + b.id())) {
                findings.add(who + " is not restored");
            }

            if (b.kind().equals("arm")) {
                if (!gate(b).contains(b.text())) {
                    findings.add(who + ": the named line '" + b.text() + "' is not in its read (an instrument failure: stop)");
                }

                if (gate(b).equals(closed)) {
                    findings.add(who + " leaves v1_closed true");
                }
            } else {
                if (!gate(b).equals(closed)) {
                    findings.add(who + " moved a gate line: " + gate(b));
                }

                if (b.lines().stream().noneMatch(x -> x.startsWith("census") && x.contains(b.text()))) {
                    findings.add(who + ": no census line holds '" + b.text() + "'");
                }
            }
        }
    }

    private static List<String> gate(Block b) {
        return b.lines().stream().filter(x -> !x.startsWith("census")).toList();
    }
}
