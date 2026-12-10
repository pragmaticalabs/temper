package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/// The real captures of the live bigboy host of 2026-12-10 (`src/test/resources/bigboy-2026-12-10/CAPTURE.txt` names host, commands, date, kernel and
/// systemd): the byte-exact text of the kernel's files, never a fixture's idea of them.
final class BigboyCapture {
    static final String DIR = "/bigboy-2026-12-10/";
    /// The agent's `/proc/self/cgroup` there: `0::/temper.slice/user@1002.service/app.slice/temper-agent.service`.
    static final String PROC_SELF_CGROUP = text("proc-self-cgroup.txt");
    static final String UNIT = "temper.slice/user@1002.service/app.slice/temper-agent.service";
    static final String JOB_PARENT = "temper.slice/user@1002.service/app.slice";

    private BigboyCapture() {}

    static String text(String name) {
        try (var in = BigboyCapture.class.getResourceAsStream(DIR + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// `pinned = current - (active_file + inactive_file - file_dirty - file_writeback) - slab_reclaimable` over a captured `memory.stat`, read by the
    /// test itself so the expected figure does not come from the code under test.
    static long pinned(String currentFile, String statFile) {
        long current = Long.parseLong(currentFile.trim());
        long active = field(statFile, "active_file");
        long inactive = field(statFile, "inactive_file");
        long dirty = field(statFile, "file_dirty");
        long writeback = field(statFile, "file_writeback");
        long slab = field(statFile, "slab_reclaimable");

        return current - (active + inactive - dirty - writeback) - slab;
    }

    private static long field(String stat, String key) {
        for (var line : stat.split("\n")) {
            var parts = line.split(" ");

            if (parts[0].equals(key)) {
                return Long.parseLong(parts[1]);
            }
        }
        throw new IllegalStateException("no " + key + " in the capture");
    }
}
