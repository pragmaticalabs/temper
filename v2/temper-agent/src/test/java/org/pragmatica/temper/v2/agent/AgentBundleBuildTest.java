package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// INSTALL A1 (C-INSTALL-PLAN, GAP-4): the agent bundle `agent-<TIP>.tar` is a build output of this module, next to the jar: exactly the three
/// files the agent runs from `~temper/.temper/agent/` (`agent.jar`, `job.sh`, `temper-terms`), plus its `.sha256`, which `agent-install` checks
/// before it unpacks anything. The shade jar alone lacks `job.sh` and `temper-terms` (design 1005). Runs in `integration-test`, after `package`, as
/// AgentJarBuildTest does. The tar is read here by its own 512-byte headers, so the test needs no tar program and no archive library.
class AgentBundleBuildTest {
    private static final Path TARGET = Path.of("target");
    private static final String TIP = System.getProperty("temper.tip", "dev");
    private static final Path TERMS = Path.of("..", "temper-terms", "src", "main", "python", "temper-terms");
    private static final Path JOB = Path.of("src", "main", "sh", "job.sh");

    private record Member(String name, int mode, byte[] bytes, char type) {}

    private static String octal(byte[] header, int from, int length) {
        var text = new String(header, from, length, StandardCharsets.US_ASCII).replace("\0", "").trim();

        return text.isEmpty()
               ? "0"
               : text;
    }

    private static List<Member> members(Path tar) throws IOException {
        var all = Files.readAllBytes(tar);
        var found = new ArrayList<Member>();
        var at = 0;

        while (at + 512 <= all.length && all[at] != 0) {
            var header = java.util.Arrays.copyOfRange(all, at, at + 512);
            var name = new String(header, 0, 100, StandardCharsets.US_ASCII).replace("\0", "");
            var mode = Integer.parseInt(octal(header, 100, 8), 8);
            var size = Integer.parseInt(octal(header, 124, 12), 8);
            var type = (char) header[156];

            found.add(new Member(name, mode, java.util.Arrays.copyOfRange(all, at + 512, at + 512 + size), type));
            at += 512 + ((size + 511) / 512) * 512;
        }
        return found;
    }

    private static Map<String, Member> byName(Path tar) throws IOException {
        var map = new TreeMap<String, Member>();

        members(tar).forEach(m -> map.put(m.name(), m));
        return map;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Path bundle() {
        return TARGET.resolve("agent-" + TIP + ".tar");
    }

    @Test
    void bundle_holdsExactlyTheThreeFilesTheAgentRunsFrom_flatAndRegular() throws Exception {
        assertThat(bundle()).as("the bundle is built next to the jar").isRegularFile();

        var found = members(bundle());

        assertThat(found).extracting(Member::name).containsExactlyInAnyOrder("agent.jar", "job.sh", "temper-terms");
        assertThat(found).extracting(Member::type).as("regular files only: no directory, no link").containsOnly('0');
    }

    @Test
    void bundle_filesAreTheBuildOutputAndTheSources_byteForByte() throws Exception {
        var files = byName(bundle());

        assertThat(files.get("agent.jar").bytes()).isEqualTo(Files.readAllBytes(TARGET.resolve("agent.jar")));
        assertThat(files.get("job.sh").bytes()).isEqualTo(Files.readAllBytes(JOB));
        assertThat(files.get("temper-terms").bytes()).isEqualTo(Files.readAllBytes(TERMS));
    }

    @Test
    void bundle_scriptsAreExecutable_theJarIsNot() throws Exception {
        var files = byName(bundle());

        assertThat(files.get("job.sh").mode() & 0111).as("job.sh runs as the unit's script").isEqualTo(0111);
        assertThat(files.get("temper-terms").mode() & 0111).as("temper-terms is run by agent-install and by the agent").isEqualTo(0111);
        assertThat(files.get("agent.jar").mode() & 0111).isZero();
    }

    @Test
    void bundleSha256_isTheTarsDigest_inTheCheckFormat() throws Exception {
        var sums = Files.readString(Path.of(bundle() + ".sha256"));

        assertThat(sums).isEqualTo(sha256(Files.readAllBytes(bundle())) + "  agent-" + TIP + ".tar\n");
    }
}
