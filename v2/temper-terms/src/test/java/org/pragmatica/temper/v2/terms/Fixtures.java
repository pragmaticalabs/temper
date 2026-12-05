package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/// Fixture terms files and meminfo files. Every term has its own non-round value, so a formula that drops or doubles one
/// term prints a different number. The literal expected numbers live in Expected, computed by hand from these values.
final class Fixtures {
    static final String HOST = "cloudbb-10";
    static final List<String> TERM_NAMES = List.of("arc_cap", "L", "t_L", "S", "S_min", "C", "P", "reserve", "watermark", "A", "disk_floor");
    static final List<String> MARGINED = List.of("L", "S", "P", "reserve");
    static final List<String> FIELDS = List.of("value", "provisional", "measured_in", "basis");
    /// MemTotal of the baseline live fixture: 65536000 kB = the file's memtotal 67108864000 bytes (file == live: no drop).
    static final long LIVE_TOTAL_KB = 65_536_000L;
    static final long LIVE_FREE_KB = 12_345_678L;
    static final long LIVE_KRECLAIMABLE_KB = 2_345L;

    static final String CONTROLLER = """
        schema = 1
        host = "cloudbb-10"
        controller = true
        memtotal = 67108864000

        [m]
        value = 0.25
        provisional = true
        basis = "D585 guess"

        [terms.arc_cap]
        value = 4294967296
        provisional = false
        measured_in = "S0"
        basis = "C5: zfs_arc_max"

        [terms.L]
        value = 8589934592
        provisional = false
        measured_in = "S0"
        basis = "C5 user.slice day peak, m=0.25"

        [terms.t_L]
        value = 3221225472
        provisional = true
        measured_in = "none"
        basis = "D601 guess"

        [terms.S]
        value = 5368709120
        provisional = true
        measured_in = "S0"
        basis = "C5 system.slice day peak, m=0.25"

        [terms.S_min]
        value = 2147483648
        provisional = true
        measured_in = "none"
        basis = "D724 guess"

        [terms.C]
        value = 2500000000
        provisional = true
        measured_in = "S3A"
        basis = "S3A temperd peak, +50%"

        [terms.P]
        value = 1073742823
        provisional = true
        measured_in = "S3A"
        basis = "S3A temper-pg peak, m=0.25"

        [terms.reserve]
        value = 2214592512
        provisional = false
        measured_in = "S0"
        basis = "C5 pinned_uncharged day peak, m=0.25"

        [terms.watermark]
        value = 167772160
        provisional = false
        measured_in = "S0"
        basis = "C5 zoneinfo high x4096"

        [terms.A]
        value = 1610625081
        provisional = true
        measured_in = "S2"
        basis = "AgentPinnedPeak over S2 tests, +50%"

        [terms.disk_floor]
        value = 53687091200
        provisional = true
        measured_in = "none"
        basis = "D732 guess"

        [drift]
        min_free_kbytes = 67584
        watermark_scale_factor = 10
        """;

    private Fixtures() {}

    static String nonController() {
        return dropBlock(dropBlock(replace(CONTROLLER, "controller = true", "controller = false"), "terms.C"), "terms.P");
    }

    static String replace(String text, String from, String to) {
        if (!text.contains(from)) {
            throw new IllegalArgumentException("fixture has no '" + from + "'");
        }
        return text.replace(from, to);
    }

    /// Removes the table [name] and its lines, up to the next blank line.
    static String dropBlock(String text, String name) {
        var pattern = Pattern.compile("(?m)^\\[" + Pattern.quote(name) + "]\\n(?:.+\\n)*\\n?");
        var matcher = pattern.matcher(text);
        if (!matcher.find()) {
            throw new IllegalArgumentException("fixture has no block " + name);
        }
        return matcher.replaceFirst("");
    }

    /// Replaces the line `field = ...` inside block [name] with `replacement` (a full line, or "" to drop it).
    static String setField(String text, String block, String field, String replacement) {
        var pattern = Pattern.compile("(?m)(^\\[" + Pattern.quote(block) + "]\\n(?:.+\\n)*?)" + field + " = .*\\n");
        var matcher = pattern.matcher(text);
        if (!matcher.find()) {
            throw new IllegalArgumentException("fixture has no " + block + "." + field);
        }
        return matcher.replaceFirst(literal(matcher.group(1)) + literal(replacement.isEmpty() ? "" : replacement + "\n"));
    }

    private static String literal(String s) {
        return Matcher.quoteReplacement(s);
    }

    static String meminfo(long totalKb, long freeKb, long kreclaimableKb) {
        return "MemTotal:       " + totalKb + " kB\nMemFree:        " + freeKb + " kB\nMemAvailable:    9999999 kB\n"
               + "Buffers:           1234 kB\nKReclaimable:   " + kreclaimableKb + " kB\nSwapTotal:             0 kB\n";
    }

    static String liveMeminfo() {
        return meminfo(LIVE_TOTAL_KB, LIVE_FREE_KB, LIVE_KRECLAIMABLE_KB);
    }

    static Path write(Path dir, String name, String content) {
        try {
            return Files.writeString(dir.resolve(name), content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
