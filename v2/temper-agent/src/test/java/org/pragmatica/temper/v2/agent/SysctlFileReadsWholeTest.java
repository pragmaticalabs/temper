package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;


/// R-DRIFT-1: a /proc/sys file reports size 0 and its sysctl handler answers end-of-file at any offset after 0. The agent's file read
/// returned only the first byte of it on JDK 25 (bigboy 2026-12-11: `6` of `67584`), so the drift read failed at every poll and the host
/// offered nothing. This reads the REAL files of the machine it runs on (CI and the build hosts are Linux) through the production
/// adapter and compares them with `cat`: it runs in the unit suite, never skipped, so CI counts it.
class SysctlFileReadsWholeTest {
    @ParameterizedTest
    @EnumSource(value = HostPath.class, names = {"VM_MIN_FREE_KBYTES", "VM_WATERMARK_SCALE_FACTOR"})
    void aSysctlFileIsReadWholeAsCatPrintsIt(HostPath file) throws IOException, InterruptedException {
        var expected = cat(file.path());
        var read = HostAdapters.rootedFiles(Path.of("/")).read(file.path());

        assertThat(expected).as("<<cat prints the value and its line end>>").endsWith("\n").hasSizeGreaterThan(1);
        String text = read.fold(cause -> "FAILED " + cause.message(), found -> found);

        assertThat(text).isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(value = HostPath.class, names = {"VM_MIN_FREE_KBYTES", "VM_WATERMARK_SCALE_FACTOR"})
    void theDriftReadOfASysctlParsesItsNumber(HostPath file) throws IOException, InterruptedException {
        var parsed = HostText.read(HostAdapters.rootedFiles(Path.of("/")), file).flatMap(table -> table.number());

        String text = parsed.fold(cause -> "FAILED " + cause.message(), String::valueOf);

        assertThat(text).isEqualTo(cat(file.path()).strip());
    }

    private static String cat(String path) throws IOException, InterruptedException {
        var process = new ProcessBuilder("cat", path).redirectErrorStream(true).start();
        var out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(out).isZero();
        return out;
    }
}
