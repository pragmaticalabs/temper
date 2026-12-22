package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/// Cattle phase 1 (design §2.2, owner-approved 2026-12-21): a PROFILE file (`ops/v2/provision/profiles/<type>.toml`) is the terms schema with
/// `profile = "<type>"` in place of `host`, plus a `[bounds]` table (watermark_max, nproc_min, zfs, disk_free_min) that the boot measurement
/// (phase 2) holds a fresh server to. Enforcer: temper-terms validate_schema (the shape, every file reader) and check_invariants (the bounds
/// against the file's own booking, `check` only). Failure input: a profile with no bounds, or with both `host` and `profile`, that exits 0.
class ProfileTermsTest {
    private static final List<String> FILE_READERS = List.of("check", "get L", "get disk_floor", "derive q");
    static final String BOUNDS = """

        [bounds]
        watermark_max = 167772160
        nproc_min = 16
        zfs = false
        disk_free_min = 53687091200
        """;

    record Case(String name, String text) {
        @Override
        public String toString() {
            return name;
        }
    }

    static String profile() {
        return Fixtures.replace(Fixtures.nonController(), "host = \"cloudbb-10\"", "profile = \"cx53\"") + BOUNDS;
    }

    private static Case on(String name, UnaryOperator<String> edit) {
        return new Case(name, edit.apply(profile()));
    }

    @Test
    void aProfileWithBounds_passesEveryFileReader(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", profile());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : FILE_READERS) {
            Asserts.oneInteger(Commands.run(command, terms, meminfo), command);
        }
    }

    @Test
    void aHostFile_isReadAsBefore_withNoBounds(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.nonController());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.oneInteger(Commands.run("check", terms, meminfo), "check");
    }

    static Stream<Case> schemaCases() {
        return Stream.of(on("profile without [bounds]", t -> t.replace(BOUNDS, "\n")),
                         on("both host and profile", t -> Fixtures.replace(t, "profile = \"cx53\"", "host = \"cloudbb-10\"\nprofile = \"cx53\"")),
                         on("neither host nor profile", t -> Fixtures.replace(t, "profile = \"cx53\"\n", "")),
                         new Case("host file with [bounds]", Fixtures.nonController() + BOUNDS),
                         on("profile int", t -> Fixtures.replace(t, "profile = \"cx53\"", "profile = 53")),
                         on("profile empty", t -> Fixtures.replace(t, "profile = \"cx53\"", "profile = \"\"")),
                         on("bounds unknown key", t -> Fixtures.replace(t, "zfs = false\n", "zfs = false\narc = 0\n")),
                         on("bounds watermark_max missing", t -> Fixtures.replace(t, "watermark_max = 167772160\n", "")),
                         on("bounds nproc_min missing", t -> Fixtures.replace(t, "nproc_min = 16\n", "")),
                         on("bounds zfs missing", t -> Fixtures.replace(t, "zfs = false\n", "")),
                         on("bounds disk_free_min missing", t -> Fixtures.replace(t, "disk_free_min = 53687091200\n", "")),
                         on("bounds watermark_max string", t -> Fixtures.replace(t, "watermark_max = 167772160", "watermark_max = \"167772160\"")),
                         on("bounds watermark_max negative", t -> Fixtures.replace(t, "watermark_max = 167772160", "watermark_max = -1")),
                         on("bounds nproc_min zero", t -> Fixtures.replace(t, "nproc_min = 16", "nproc_min = 0")),
                         on("bounds nproc_min float", t -> Fixtures.replace(t, "nproc_min = 16", "nproc_min = 16.0")),
                         on("bounds zfs int", t -> Fixtures.replace(t, "zfs = false", "zfs = 0")),
                         on("bounds disk_free_min bool", t -> Fixtures.replace(t, "disk_free_min = 53687091200", "disk_free_min = true")),
                         on("bounds not a table", t -> Fixtures.replace(t, BOUNDS, "\nbounds = 1\n")),
                         new Case("profile with controller = true", Fixtures.replace(Fixtures.CONTROLLER, "host = \"cloudbb-10\"", "profile = \"cx53\"") + BOUNDS));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("schemaCases")
    void aMalformedProfile_isRefused83TermsSchema_byEveryFileReader(Case schemaCase, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", schemaCase.text());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : FILE_READERS) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-schema", schemaCase + " / " + command);
        }
    }

    /// The bounds must not admit a server the booking does not cover: a watermark above the booked `terms.watermark` would leave Q
    /// smaller than the file books, and a free-disk bound below `terms.disk_floor` would admit a server the disk floor refuses.
    static Stream<Case> boundsCases() {
        return Stream.of(on("watermark_max above the booked watermark", t -> Fixtures.replace(t, "watermark_max = 167772160", "watermark_max = 167772161")),
                         on("disk_free_min below the disk floor", t -> Fixtures.replace(t, "disk_free_min = 53687091200", "disk_free_min = 53687091199")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("boundsCases")
    void boundsLooserThanTheBooking_areRefused83TermsBounds_byCheck(Case boundsCase, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", boundsCase.text());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run("check", terms, meminfo), 83, "terms-bounds", boundsCase.name());
    }
}
