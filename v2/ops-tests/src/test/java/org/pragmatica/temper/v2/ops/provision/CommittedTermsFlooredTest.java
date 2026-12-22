package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SWITCH-R8: every committed terms file carries its host's MemTotal floored to a multiple of 256 MiB (a floor, not a measurement).
/// Failure input: a byte-exact measurement (cloudbb-14's 32853487616) committed as the file's memtotal.
class CommittedTermsFlooredTest {
    private static final long STEP = 268_435_456L;
    private static final Path TERMS = Path.of("..", "..", "ops", "v2", "provision", "terms").toAbsolutePath().normalize();
    private static final Pattern MEMTOTAL = Pattern.compile("(?m)^memtotal = ([0-9]+)$");
    /// cloudbb-14, 15 and 16 were ruled too; their hosts and terms files are deleted (cattle phase 1)
    private static final Map<String, Long> RULED = Map.of("bigboy", 33_285_996_544L);

    @Test
    void everyCommittedTermsFile_carriesAMultipleOf256MiB() throws Exception {
        try (var files = Files.list(TERMS)) {
            var all = files.filter(p -> p.toString().endsWith(".toml")).toList();

            assertThat(all).as("terms files under %s", TERMS).isNotEmpty();

            for (var file : all) {
                var m = MEMTOTAL.matcher(Files.readString(file));

                assertThat(m.find()).as("%s has a memtotal line", file.getFileName()).isTrue();
                assertThat(Long.parseLong(m.group(1)) % STEP).as("%s memtotal %s mod 256 MiB", file.getFileName(), m.group(1)).isZero();
            }
        }
    }

    @Test
    void theRuledHosts_carryTheRuledFloors() throws Exception {
        for (var e : RULED.entrySet()) {
            var m = MEMTOTAL.matcher(Files.readString(TERMS.resolve(e.getKey() + ".toml")));

            assertThat(m.find()).isTrue();
            assertThat(Long.parseLong(m.group(1))).as("%s memtotal", e.getKey()).isEqualTo(e.getValue());
        }
    }
}
