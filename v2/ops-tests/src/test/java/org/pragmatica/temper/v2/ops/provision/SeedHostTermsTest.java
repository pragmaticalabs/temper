package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// I3-I6 (q0, S, malformed and provisional terms) and I13 (`capped`: pinned * (1 + m) < the cap about to be written). Every refusal is rc 3 with the root byte-identical
/// and no root-io write call.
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
        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(0)).isEmpty();
        assertThat(fx.dropLines()).isEmpty();
    }

    @Test
    void q0BelowQMinIsRefusedAndQMinItselfIsAccepted() throws Exception {
        var before = fx.snapshot();

        refused(fx.apply("--q0", "8589934591"), before);
        assertThat(fx.apply("--q0", "8G").rc()).isZero();
    }

    @Test
    void q0AboveTheClosedSumIsRefusedAndTheCeilingItselfIsAccepted() throws Exception {
        var before = fx.snapshot();

        refused(fx.apply("--q0", "" + (SeedHostFixture.CEILING + 1)), before);
        assertThat(fx.apply("--q0", "" + SeedHostFixture.CEILING).rc()).isZero();
    }

    @Test
    void aMalformedQ0IsRefused() throws Exception {
        var before = fx.snapshot();

        refused(fx.apply("--q0", "0"), before);
        refused(fx.apply("--q0", "8GB"), before);
        refused(fx.apply("--q0=-8G"), before);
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
        fx.pinned("temper.slice", SeedHostFixture.GIB * 8);

        var before = fx.snapshot();

        refused(fx.apply(), before);
    }

    @Test
    void theCappedBoundaryIsPinnedTimesOnePlusMAtOrAboveTheCap() throws Exception {
        // q0 = 10 GiB, m = 0.25: pinned = 8 GiB gives exactly the cap, refused (>=); one byte less is accepted
        var queue = 10L * SeedHostFixture.GIB;

        fx.pinned("temper.slice", queue / 5 * 4);

        var before = fx.snapshot();

        refused(fx.apply("--q0", "10G"), before);
        fx.pinned("temper.slice", queue / 5 * 4 - 1);
        assertThat(fx.apply("--q0", "10G").rc()).isZero();
    }

    @Test
    void pinnedIsCurrentLessReclaimableCacheAndSlab() throws Exception {
        var q = SeedHostFixture.GIB * 8;

        // a big current that is all clean cache and reclaimable slab is not pinned: accepted
        fx.cgroup("temper.slice", 4 * q, 3 * q, 0, 0, q - 100);
        assertThat(fx.apply().rc()).isZero();
    }

    @Test
    void dirtyAndWritebackPagesStayPinned() throws Exception {
        var q = SeedHostFixture.GIB * 8;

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
            fx.relax();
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
