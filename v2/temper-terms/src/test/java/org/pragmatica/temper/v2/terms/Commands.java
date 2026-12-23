package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/// THE command set (r3 §1 as extended by C-WP9-TERMS: one integer each, plus `get disk_floor`) and how a test calls it: --terms-file
/// for the commands that read the file, --meminfo-file for the commands that read live. The `sha256` verb (C-WP9-TERMS) prints 64
/// hex characters, not an integer, so it is NOT in `all()`; `line` and `readsFile` know it.
final class Commands {
    static final List<String> GET_TERMS = List.of("memtotal", "L", "t_L", "S", "S_min", "C", "P", "A", "m_ppm", "arc_cap", "reserve",
                                                  "watermark", "min_free_kbytes", "watermark_scale_factor", "disk_floor", "provisional_count");
    static final List<String> DERIVE = List.of("q", "bmax", "h_nominal", "headroom_base", "agent memory_max", "agent xmx", "agent non_heap",
                                               "agent git_max",
                                               "temperd memory_max", "temperd memory_min", "temperd xmx");
    static final List<String> LIVE = List.of("total", "free", "kreclaimable");
    static final String SHA256 = "sha256";
    static final Set<String> NEEDS_CONTROLLER = Set.of("get C", "get P", "derive temperd memory_max", "derive temperd memory_min",
                                                       "derive temperd xmx");

    private Commands() {}

    /// Every integer command line of the set, as words: 16 gets, 10 derives, 3 lives, check, schema.
    static List<String> all() {
        var all = new ArrayList<String>();
        GET_TERMS.forEach(t -> all.add("get " + t));
        DERIVE.forEach(d -> all.add("derive " + d));
        LIVE.forEach(l -> all.add("live " + l));
        all.add("check");
        all.add("schema");
        return all;
    }

    static List<String> deriveCommands() {
        return DERIVE.stream().map(d -> "derive " + d).toList();
    }

    static Stream<String> allStream() {
        return all().stream();
    }

    static Stream<String> validOnNonController() {
        return all().stream().filter(c -> !NEEDS_CONTROLLER.contains(c));
    }

    static boolean readsFile(String command) {
        return command.startsWith("get ") || command.startsWith("derive ") || command.equals("check") || command.equals(SHA256);
    }

    static boolean readsLive(String command) {
        return command.startsWith("derive ") || command.startsWith("live ") || command.equals("check");
    }

    static String[] line(String command, Path terms, Path meminfo) {
        var words = new ArrayList<>(List.of(command.split(" ")));
        if (readsFile(command)) {
            words.add("--terms-file");
            words.add(terms.toString());
        }
        if (readsLive(command)) {
            words.add("--meminfo-file");
            words.add(meminfo.toString());
        }
        return words.toArray(String[]::new);
    }

    static TermsProgram.Outcome run(String command, Path terms, Path meminfo) {
        return TermsProgram.run(line(command, terms, meminfo));
    }
}
