package org.pragmatica.temper.v2.ops.diag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/diag/c17-overlap` (S0 C17): from slabinfo, each cache's `reclaim_account` flag and the ARC kstats it prints the
/// `[terms.overlap]` block: the sum, over ARC's dnode, dbuf and header components, of the bytes of the cache holding that component
/// when that cache is flagged reclaimable (a component is never counted for more than the cache holds). Every guess errs toward a
/// HIGHER pinned_uncharged: a component with no mapped cache (bonus) or whose cache is missing counts at its full arcstats size. It reads three files, given
/// by option so a test needs no root and no ZFS, and WRITES NOTHING: stdout is the block, a refusal prints nothing on stdout.
class C17OverlapTest {
    static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "diag", "c17-overlap").toAbsolutePath().normalize();
    private static final String HEADER = "slabinfo - version: 2.1\n# name            <active_objs> <num_objs> <objsize> <objperslab> <pagesperslab> : tunables <limit> <batchcount> <sharedfactor> : slabdata <active_slabs> <num_slabs> <sharedavail>\n";

    @TempDir
    Path dir;

    private record Outcome(int exit, String stdout, String stderr) {}

    /// `lines` are slabinfo rows (4096-byte pages: bytes = num_slabs x pagesperslab x 4096); `reclaim` maps a cache to its flag file.
    private Outcome run(List<String> lines, java.util.Map<String, String> reclaim, String arcstats, String... extra) throws IOException, InterruptedException {
        var slab = Files.writeString(dir.resolve("slabinfo"), HEADER + String.join("\n", lines) + "\n");
        var sys = Files.createDirectories(dir.resolve("sys"));

        for (var entry : reclaim.entrySet()) {
            Files.writeString(Files.createDirectories(sys.resolve(entry.getKey())).resolve("reclaim_account"), entry.getValue() + "\n");
        }
        var arc = Files.writeString(dir.resolve("arcstats"), "13 1 0x01 123 33456 1234 5678\nname type data\nhits 4 1\n" + arcstats);
        var out = dir.resolve("out.txt");
        var err = dir.resolve("err.txt");
        var command = new java.util.ArrayList<>(List.of("python3", "-I", SCRIPT.toString(), "--slabinfo", slab.toString(),
                                                        "--sysfs", sys.toString(), "--arcstats", arc.toString(), "--date", "2026-12-12"));

        command.addAll(List.of(extra));
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));

        builder.environment().put("PATH", "/usr/bin:/bin");
        builder.redirectOutput(out.toFile()).redirectError(err.toFile());
        var rc = HermeticProcess.start(builder).waitFor();

        return new Outcome(rc, Files.readString(out), Files.readString(err));
    }

    private static String slab(String name, long bytes) {
        return name + " 1 1 1024 4 1 : tunables 0 0 0 : slabdata 0 " + bytes / 4096 + " 0";
    }

    private static String arc(long dnode, long dbuf, long bonus, long hdr) {
        return "dnode_size 4 " + dnode + "\ndbuf_size 4 " + dbuf + "\nbonus_size 4 " + bonus + "\nhdr_size 4 " + hdr + "\nsize 4 99\n";
    }

    private static final long MIB = 1 << 20;

    @Test
    void sumsTheArcComponentsHeldInReclaimableCaches_andPrintsTheTermsBlock() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB), slab("dmu_buf_impl_t", 300 * MIB), slab("arc_buf_hdr_t_full", 100 * MIB), slab("kmalloc-64", MIB)),
                      java.util.Map.of("dnode_t", "1", "dmu_buf_impl_t", "1", "arc_buf_hdr_t_full", "1", "kmalloc-64", "0"),
                      arc(500 * MIB, 200 * MIB, 50 * MIB, 40 * MIB));

        assertThat(out.exit()).as(out.stderr()).isZero();
        // dnode: min(500, 800) + dbuf: min(200, 300) + hdr (l2only absent: full size) 40 + bonus (no mapped cache: full size) 50 = 790 MiB
        assertThat(out.stdout()).startsWith("[terms.overlap]\nvalue = " + 790 * MIB + "\nprovisional = true\nmeasured_in = \"S0\"\nbasis = \"C17 2026-12-12");
        assertThat(out.stdout()).contains("dnode_t").contains("dmu_buf_impl_t");
    }

    @Test
    void aComponentIsNeverCountedForMoreThanItsCacheHolds() throws Exception {
        var out = run(List.of(slab("dnode_t", 100 * MIB)), java.util.Map.of("dnode_t", "1"), arc(500 * MIB, 0, 0, 0));

        assertThat(out.stdout()).contains("value = " + 100 * MIB + "\n");
    }

    @Test
    void aCacheNotFlaggedReclaimable_contributesNothing() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB), slab("dmu_buf_impl_t", 300 * MIB)),
                      java.util.Map.of("dnode_t", "0", "dmu_buf_impl_t", "1"),
                      arc(500 * MIB, 200 * MIB, 0, 0));

        assertThat(out.stdout()).contains("value = " + 200 * MIB + "\n");
    }

    @Test
    void noReclaimableCache_isAMeasuredZero_notAnAbsentTerm() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB)), java.util.Map.of("dnode_t", "0"), arc(500 * MIB, 0, 0, 0));

        assertThat(out.exit()).as(out.stderr()).isZero();
        assertThat(out.stdout()).contains("value = 0\n");
    }

    @Test
    void aCacheMissingFromSlabinfo_countsItsComponentAtFullArcSize_andIsNamedInTheBasis() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB)), java.util.Map.of("dnode_t", "1"), arc(500 * MIB, 200 * MIB, 0, 0));

        assertThat(out.stdout()).contains("value = " + 700 * MIB + "\n").contains("dmu_buf_impl_t: not in slabinfo");
    }

    @Test
    void aComponentWithNoMappedCache_countsAtItsFullArcstatsSize() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB)), java.util.Map.of("dnode_t", "0"), arc(0, 0, 70 * MIB, 0));

        assertThat(out.stdout()).contains("value = " + 70 * MIB + "\n").contains("bonus_size 73400320 B -> 73400320 B");
    }

    @Test
    void anUnmappedCacheFlaggedReclaimable_contributesNothingToTheSum() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB), slab("kmalloc-rcl-64", 900 * MIB)),
                      java.util.Map.of("dnode_t", "0", "kmalloc-rcl-64", "1"), arc(500 * MIB, 0, 0, 0));

        assertThat(out.stdout()).contains("value = 0\n").doesNotContain("kmalloc-rcl-64");
    }

    @Test
    void theBasisCarriesTheScriptsGitBlobSha() throws Exception {
        var bytes = Files.readAllBytes(SCRIPT);
        var digest = java.security.MessageDigest.getInstance("SHA-1");

        digest.update(("blob " + bytes.length + "\0").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        var sha = java.util.HexFormat.of().formatHex(digest.digest(bytes));
        var out = run(List.of(slab("dnode_t", MIB)), java.util.Map.of("dnode_t", "0"), arc(0, 0, 0, 0), "--host", "h1");

        assertThat(out.stdout()).contains("blob " + sha + ",");
    }

    @Test
    void theBasisNamesTheHostGiven_andTheHostItRunsOnByDefault() throws Exception {
        var given = run(List.of(slab("dnode_t", MIB)), java.util.Map.of("dnode_t", "0"), arc(0, 0, 0, 0), "--host", "cloudbb-77");
        var own = run(List.of(slab("dnode_t", MIB)), java.util.Map.of("dnode_t", "0"), arc(0, 0, 0, 0));
        var name = new String(HermeticProcess.start(new ProcessBuilder("uname", "-n")).getInputStream().readAllBytes()).strip();

        assertThat(given.stdout()).contains("C17 2026-12-12 cloudbb-77, c17-overlap blob ");
        assertThat(own.stdout()).contains("C17 2026-12-12 " + name + ", c17-overlap blob ");
    }

    @Test
    void anArcstatsWithoutAComponent_refusesWithNothingOnStdout() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB)), java.util.Map.of("dnode_t", "1"), "dnode_size 4 5\ndbuf_size 4 5\nhdr_size 4 5\n");

        assertThat(out.exit()).isNotZero();
        assertThat(out.stdout()).isEmpty();
        assertThat(out.stderr()).contains("bonus_size");
    }

    @Test
    void aReclaimFlagThatIsNotZeroOrOne_refusesWithNothingOnStdout() throws Exception {
        var out = run(List.of(slab("dnode_t", 800 * MIB)), java.util.Map.of("dnode_t", "yes"), arc(500 * MIB, 0, 0, 0));

        assertThat(out.exit()).isNotZero();
        assertThat(out.stdout()).isEmpty();
    }

    @Test
    void anUnreadableSlabinfo_refusesWithNothingOnStdout() throws Exception {
        var out = run(List.of(), java.util.Map.of(), arc(0, 0, 0, 0));

        Files.delete(dir.resolve("slabinfo"));
        var again = HermeticProcess.cleared(HermeticProcess.builder(List.of("python3", "-I", SCRIPT.toString(), "--slabinfo", dir.resolve("slabinfo").toString(),
                                                                               "--sysfs", dir.resolve("sys").toString(), "--arcstats", dir.resolve("arcstats").toString())));

        again.environment().put("PATH", "/usr/bin:/bin");
        again.redirectErrorStream(false).redirectOutput(dir.resolve("o2").toFile()).redirectError(dir.resolve("e2").toFile());
        assertThat(HermeticProcess.start(again).waitFor()).isNotZero();
        assertThat(Files.readString(dir.resolve("o2"))).isEmpty();
        assertThat(out.stdout()).as("the first run, with no cache at all, is a measured zero").contains("value = 0\n");
    }

    @Test
    void theScriptWritesNothing_itOpensItsInputsReadOnly() throws Exception {
        var text = Files.readString(SCRIPT);

        assertThat(text).doesNotContain("open(path, \"w").doesNotContain("os.write").doesNotContain("subprocess");
    }
}
