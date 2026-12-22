package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// I1 (G5: `--through S2` writes exactly the S2 rows) and I2 (nothing is written outside the table). The expected set is read from `seed-host table`, the script's one
/// write table, never from a copy of it here.
class SeedHostWriteTableTest {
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

    @Test
    void throughS2WritesExactlyTheS2Rows() throws Exception {
        var table = fx.table("--through", "S2");
        var ids = table.stream().map(r -> r[0]).toList();

        assertThat(ids).containsExactlyInAnyOrder("w1", "w2", "w3", "w4", "w5", "w6", "w7", "w8", "w9", "w20", "w21", "w22", "wp1", "wp2", "w12");
        assertWrites(table, "--through", "S2");
        assertThat(fx.physical("/etc/systemd/system/user.slice.d/90-temper.conf")).doesNotExist();
        assertThat(fx.physical("/etc/systemd/system/system.slice.d/90-temper.conf")).doesNotExist();
        assertThat(fx.physical("/etc/systemd/system/user-<T>.slice.d/90-temper.conf")).doesNotExist();
    }

    @Test
    void bareApplyWritesTheCutoverSet() throws Exception {
        var table = fx.table();

        assertThat(table.stream().map(r -> r[0]).toList()).containsExactlyInAnyOrder("w1", "w2", "w3", "w4", "w5", "w6", "w7", "w8", "w9", "w20", "w21", "w22", "w13", "w14", "w18", "wp1", "wp2", "w12");
        assertWrites(table);
        assertThat(fx.table("--through", "S3")).usingRecursiveComparison().isEqualTo(table);
    }

    @Test
    void everyRowHasAStageAndAKind() throws Exception {
        for (var row : fx.table()) {
            assertThat(row).hasSize(4);
            assertThat(row[1]).isIn("S2", "S3");
            assertThat(row[2]).isIn("file", "dir", "link", "tdir", "odir", "terra", "ledger");
            assertThat(row[3]).matches("(/|<home>/|<docker-root>).*").doesNotContain("..");
        }
    }

    @Test
    void anUnknownStageIsAUsageError() throws Exception {
        assertThat(fx.apply("--through", "S9").rc()).isEqualTo(2);
        assertThat(fx.raw("table", "--through", "S9").rc()).isEqualTo(2);
        assertThat(fx.snapshot().keySet()).noneMatch(k -> k.endsWith("temper.slice"));
    }

    @Test
    void aHostileTermValueNeverWritesOutsideTheTable() throws Exception {
        fx.plant("etc/temper/terms", fx.terms.replace("cloudbb-11", "../../x"));

        assertWrites(fx.table());
        assertThat(Files.exists(work.resolve("x"))).isFalse();
    }

    @Test
    void everyWriteCallNamesAPathOfTheTableOrItsParent() throws Exception {
        var table = fx.table();
        var allowed = SeedHostFixture.withAncestors(fx.tablePaths(table));

        assertThat(fx.apply().rc()).isZero();

        var paths = new ArrayList<String>();

        for (var call : fx.writeCalls(0)) {
            var words = call.split(" ");

            paths.add(words[0].equals("ledger-append") ? words[1] : words[words.length - 1]);
        }

        assertThat(fx.dropLines().stream().filter(l -> !SeedHostFixture.READ_ONLY_DROPS.contains(SeedHostFixture.dropVerb(l)) && !SeedHostFixture.isDocker(l)).map(SeedHostFixture::dropVerb)).containsOnly("mkdir");

        for (var drop : fx.writingDrops(0)) {
            var words = drop.split(" ");

            paths.add(words[words.length - 1].substring(fx.root.toString().length()));
        }

        assertThat(paths).isNotEmpty().allMatch(allowed::contains);
    }

    private void assertWrites(List<String[]> table, String... extra) throws Exception {
        var before = fx.snapshot();

        assertThat(fx.apply(extra).rc()).isZero();

        var changed = SeedHostFixture.changed(before, fx.snapshot());

        changed.removeIf(c -> c.startsWith("srv/temper/m2-seed-terra-" + TerraFixture.PIN.substring(0, 12) + "/"));  // the tree of row w21 is one row: install-terra writes it, root-io's rule is its list
        var rows = new TreeSet<String>();
        var leaves = new TreeSet<String>();

        for (var r : table) {
            var rel = fx.root.relativize(fx.physical(r[3])).toString();

            rows.add(rel);

            if (!List.of("dir", "tdir", "odir", "terra").contains(r[2])) {
                leaves.add(rel);
            }
        }

        var allowed = new TreeSet<String>();

        for (var p : SeedHostFixture.withAncestors(fx.tablePaths(table))) {
            allowed.add(fx.root.relativize(fx.physical(p)).toString());
        }

        var changedLeaves = new TreeSet<String>();

        for (var c : changed) {
            if (!Files.isDirectory(fx.root.resolve(c), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                changedLeaves.add(c);
            }
        }

        assertThat(changedLeaves).as("the files and links a run changed are exactly the table's").isEqualTo(leaves);
        assertThat(allowed).as("directories a run touched are table rows or their ancestors").containsAll(changed);
        rows.removeIf(before::containsKey);  // a directory the fixture staged before the run (srv/temper, srv/temper/incoming) is not changed by it
        assertThat(changed).containsAll(rows);
    }
}
