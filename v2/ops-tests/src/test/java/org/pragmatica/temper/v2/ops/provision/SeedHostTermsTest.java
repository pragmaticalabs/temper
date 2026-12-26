package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// I3-I6 (Q derived from the terms, S, malformed and provisional terms) and I13 (`capped`: pinned * (1 + m) < the cap about to be written). Every refusal is rc 3 with the root byte-identical
/// and no root-io write call.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostTermsTest {
    @TempDir
    Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    private void refused(SeedHostFixture.Out out, java.util.Map<String, String> before) throws Exception {
        fx.assertRefused(out, before);
    }

    /// the terms that make `temper-terms derive q` equal `q`: only the reserve moves
    private static Map<String, String> termsWithQ(long q) {
        return Map.of("reserve", "" + (SeedHostFixture.MEMTOTAL - SeedHostFixture.ARC_CAP - SeedHostFixture.L - SeedHostFixture.S - SeedHostFixture.WATERMARK - q));
    }

    @Test
    void aDerivedQBelowQMinIsRefusedAndQMinItselfIsAccepted() throws Exception {
        fx.terms(termsWithQ(8 * SeedHostFixture.GIB - 1));

        var before = fx.snapshot();

        refused(fx.apply(), before);
        fx.terms(termsWithQ(8 * SeedHostFixture.GIB));
        assertThat(fx.apply().rc()).isZero();
    }

    @Test
    void theQueueSliceCapIsTheQTheTermsDeriveAndNoOtherValue() throws Exception {
        // #381 (C-358-Q): the same figure the agent's drift guard reads (`temper-terms derive q`), whatever the run's other inputs are
        var q = 12 * SeedHostFixture.GIB + 4096;

        fx.terms(termsWithQ(q));
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(fx.root.resolve("etc/systemd/system/temper.slice"))).contains("[Slice]\nMemoryMax=" + q + "\n");

        var other = 9 * SeedHostFixture.GIB;

        fx.terms(termsWithQ(other));
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(fx.root.resolve("etc/systemd/system/temper.slice"))).contains("[Slice]\nMemoryMax=" + other + "\n").doesNotContain("MemoryMax=" + q);
    }

    @Test
    void q0IsNoArgumentOfSeedHost() throws Exception {
        var before = fx.snapshot();
        var out = fx.apply("--q0", "8G");

        assertThat(out.rc()).isEqualTo(2);
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void sBelowSMinIsRefusedAndEqualIsAccepted() throws Exception {
        fx.terms(Map.of("S_min", "" + (SeedHostFixture.S + 1)));

        var before = fx.snapshot();

        refused(fx.apply(), before);
        fx.terms(Map.of("S_min", "" + SeedHostFixture.S));
        assertThat(fx.apply().rc()).isZero();
    }

    static Stream<Arguments> malformedTerms() {
        var s = "{value = 5368709120;provisional = false}";

        return Stream.of(Arguments.of("bool", "{value = true;provisional = false}"),
                         Arguments.of("string", "{value = \"5368709120\";provisional = false}"),
                         Arguments.of("float", "{value = 1.5;provisional = false}"),
                         Arguments.of("missing value", "{provisional = false}"),
                         Arguments.of("negative", "{value = -1;provisional = false}"),
                         Arguments.of("zero", "{value = 0;provisional = false}"),
                         Arguments.of("provisional not a bool", "{value = 5368709120;provisional = \"no\"}"),
                         Arguments.of("missing term", "-"),
                         Arguments.of("well formed control", s));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedTerms")
    void aMalformedTermIsRefusedAndAWellFormedOneIsNot(String name, String term) throws Exception {
        var replacements = new HashMap<String, String>();

        replacements.put("S", term);
        fx.terms(replacements);

        var before = fx.snapshot();

        if (name.endsWith("control")) {
            assertThat(fx.apply().rc()).isZero();
        } else {
            refused(fx.apply(), before);
        }
    }

    @Test
    void aTermsFileThatDoesNotParseIsRefused() throws Exception {
        fx.plant("etc/temper/terms", "schema = 1\nthis is = = not toml\n");

        var before = fx.snapshot();

        refused(fx.apply(), before);
    }

    @Test
    void aProvisionalTermIsAcceptedBeforeAMoveAndRefusedAtOne() throws Exception {
        fx.terms(Map.of("S", "{value = 5368709120;provisional = true}"));

        var before = fx.snapshot();

        refused(fx.apply("--move"), before);
        assertThat(fx.apply().rc()).isZero();
    }

    @Test
    void allFinalTermsAreAcceptedAtAMove() throws Exception {
        assertThat(fx.apply("--move").rc()).isZero();
    }

    @Test
    void aQueueSliceWhosePinnedBytesReachTheCapIsRefused() throws Exception {
        fx.pinned("temper.slice", SeedHostFixture.CEILING);

        var before = fx.snapshot();

        refused(fx.apply(), before);
    }

    @Test
    void theCappedBoundaryIsPinnedTimesOnePlusMAtOrAboveTheCap() throws Exception {
        // Q = 10 GiB (derived), m = 0.25: pinned = 8 GiB gives exactly the cap, refused (>=); one byte less is accepted
        var queue = 10L * SeedHostFixture.GIB;

        fx.terms(termsWithQ(queue));

        fx.pinned("temper.slice", queue / 5 * 4);

        var before = fx.snapshot();

        refused(fx.apply(), before);
        fx.pinned("temper.slice", queue / 5 * 4 - 1);
        assertThat(fx.apply().rc()).isZero();
    }

    @Test
    void pinnedIsCurrentLessReclaimableCacheAndSlab() throws Exception {
        var q = SeedHostFixture.CEILING;

        // a big current that is all clean cache and reclaimable slab is not pinned: accepted
        fx.cgroup("temper.slice", 4 * q, 3 * q, 0, 0, q - 100);
        assertThat(fx.apply().rc()).isZero();
    }

    @Test
    void dirtyAndWritebackPagesStayPinned() throws Exception {
        var q = SeedHostFixture.CEILING;

        fx.cgroup("temper.slice", q, q, q / 2, q / 2, 0);

        var before = fx.snapshot();

        refused(fx.apply(), before);
    }

    @Test
    void theLoginStandingAndPerUidCapsAreCheckedAtCutoverOnly() throws Exception {
        for (var cgroup : new String[][] {{"user.slice", "" + SeedHostFixture.L}, {"system.slice", "" + SeedHostFixture.S},
                                          {"user.slice/user-" + SeedHostFixture.UID_T + ".slice", "" + SeedHostFixture.T_L}}) {
            fx.pinned(cgroup[0], Long.parseLong(cgroup[1]));

            var before = fx.snapshot();

            refused(fx.apply(), before);
            assertThat(fx.apply("--through", "S2").rc()).as(cgroup[0] + " is not a cap of stage S2").isZero();
            deleteRows();
        }
    }

    @Test
    void anUnchangedCapIsNotCheckedAgain() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        fx.pinned("temper.slice", SeedHostFixture.GIB * 100);

        var calls = fx.rioLines();

        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.writeCalls(calls)).isEmpty();
    }

    private void deleteRows() throws Exception {
        fx.resetLogs();
        fx.unplant("etc/temper/ledger");

        for (var r : fx.table()) {
            if (r[2].equals("file") || r[2].equals("link")) {
                java.nio.file.Files.deleteIfExists(fx.physical(r[3]));
            }
        }
    }
}
