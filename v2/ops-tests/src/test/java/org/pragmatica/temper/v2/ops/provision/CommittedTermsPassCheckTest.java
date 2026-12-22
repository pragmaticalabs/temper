package org.pragmatica.temper.v2.ops.provision;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #488 follow-up (CTO ruling): every committed terms file passes `temper-terms check`, the same check seed-host runs before it writes
/// a slice. Failure input: the 7c99b6a71 cloud files, whose `[terms.reserve]` basis dropped `m=0.25` (terms-m, exit 83), merged green and
/// refused only on a live host. The live MemTotal is the seam's file at the terms file's own memtotal, so the check reads the file, not the build host.
class CommittedTermsPassCheckTest {
    private static final Path TERMS = Path.of("..", "..", "ops", "v2", "provision", "terms").toAbsolutePath().normalize();
    /// Cattle phase 1 (design §2.2): one profile per cloud server type, read by the same temper-terms.
    private static final Path PROFILES = Path.of("..", "..", "ops", "v2", "provision", "profiles").toAbsolutePath().normalize();
    private static final Pattern PROFILE = Pattern.compile("(?m)^profile = \"([a-z0-9]+)\"$");
    /// Hosts deleted at Hetzner (cattle design §4 step 1): a terms file of one is a host provisioning could still be pointed at.
    private static final List<String> DELETED_HOSTS = List.of("cloudbb-14", "cloudbb-15", "cloudbb-16");
    private static final Path TERMS_PROGRAM = Path.of("..", "temper-terms", "src", "main", "python", "temper-terms").toAbsolutePath().normalize();
    private static final Pattern MEMTOTAL = Pattern.compile("(?m)^memtotal = ([0-9]+)$");

    @TempDir
    Path temp;

    @Test
    void everyCommittedTermsFile_passesTheTermsCheck() throws Exception {
        try (var files = Files.list(TERMS)) {
            var all = files.filter(p -> p.toString().endsWith(".toml")).sorted().toList();

            assertThat(all).as("terms files under %s", TERMS).isNotEmpty();

            for (var file : all) {
                var result = check(file);

                assertThat(result).as("temper-terms check of %s", file.getFileName()).isEqualTo("rc=0 stderr=");
            }
        }
    }

    @Test
    void everyCommittedProfile_passesTheTermsCheck_andNamesItsOwnFile() throws Exception {
        try (var files = Files.list(PROFILES)) {
            var all = files.filter(p -> p.toString().endsWith(".toml")).sorted().toList();

            assertThat(all.stream().map(p -> p.getFileName().toString()).toList()).as("profiles under %s", PROFILES)
                                                                                 .containsExactly("ccx33.toml", "cx53.toml");

            for (var file : all) {
                var m = PROFILE.matcher(Files.readString(file));

                assertThat(m.find()).as("%s has a profile line", file.getFileName()).isTrue();
                assertThat(m.group(1) + ".toml").as("profile of %s", file.getFileName()).isEqualTo(file.getFileName().toString());
                assertThat(check(file)).as("temper-terms check of %s", file.getFileName()).isEqualTo("rc=0 stderr=");
            }
        }
    }

    @Test
    void noTermsFileNamesADeletedHost() {
        for (var host : DELETED_HOSTS) {
            assertThat(TERMS.resolve(host + ".toml")).as("terms of deleted host %s", host).doesNotExist();
        }
    }

    private String check(Path file) throws Exception {
        var m = MEMTOTAL.matcher(Files.readString(file));

        assertThat(m.find()).as("%s has a memtotal line", file.getFileName()).isTrue();

        var meminfo = temp.resolve(file.getFileName() + ".meminfo");

        Files.writeString(meminfo,
                          "MemTotal:       " + Long.parseLong(m.group(1)) / 1024 + " kB\nMemFree:        1048576 kB\nKReclaimable:    1024 kB\n");

        var process = new ProcessBuilder(List.of("/usr/bin/python3", "-I", TERMS_PROGRAM.toString(), "--terms-file", file.toString(),
                                                 "--meminfo-file", meminfo.toString(), "check")).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                                                                               .start();
        var stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).strip();

        assertThat(process.waitFor(30, TimeUnit.SECONDS)).as("temper-terms check of %s ends", file.getFileName()).isTrue();

        return "rc=" + process.exitValue() + " stderr=" + stderr;
    }
}
