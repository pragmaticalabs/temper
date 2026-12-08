package org.pragmatica.temper.v2.ops.soak;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `soak-plant` (soak-design 2.5): clones a REAL sealed ticket directory (the template) under fresh ids into the three planted classes, and
/// ages every ticket directory by setting accept.json and directory mtimes (the GC's age source).
class SoakPlantTest {
    static final Path PLANT = SoakFixture.script("soak-plant");
    static final String TEMPLATE_ID = "abcdefghijkl";
    static final long DAY = 86400;
    static final long NOW = 2_000_000_000L;

    @TempDir
    Path dir;

    private Path template() throws IOException {
        var t = Files.createDirectories(dir.resolve("template").resolve(TEMPLATE_ID));

        Files.writeString(t.resolve("accept.json"), "{\"id\":\"" + TEMPLATE_ID + "\",\"seq\":1}");
        Files.writeString(t.resolve("grant.json"), "{\"id\":\"" + TEMPLATE_ID + "\"}");
        Files.writeString(t.resolve("unit.json"), "{\"unit\":\"temper-job-" + TEMPLATE_ID + ".service\"}");
        Files.writeString(t.resolve("record.json"), "{\"id\":\"" + TEMPLATE_ID + "\",\"archive\":{\"sha256\":\"ff\"}}");
        Files.writeString(t.resolve("record.durable"), "");
        Files.write(t.resolve("archive.tar"), new byte[] {1, 2, 3, 4, (byte) 0xff});
        Files.writeString(t.resolve("uploaded"), "");
        return t;
    }

    private SoakFixture.Result plant(Path tickets, Path out, String seed) throws Exception {
        return SoakFixture.py(PLANT, "plant", "--template", template().toString(), "--tickets", tickets.toString(), "--out", out.toString(), "--seed", seed, "--now", Long.toString(NOW));
    }

    private static long ageOf(Path ticket) throws IOException {
        return NOW - Files.getLastModifiedTime(ticket.resolve("accept.json")).toMillis() / 1000;
    }

    @Test
    void theScriptIsInTheRepoAndExecutable() {
        assertThat(PLANT).isRegularFile();
        assertThat(PLANT.toFile().canExecute()).isTrue();
    }

    @Test
    void plantWrites30LostOld30TUploadAnd60UnsealedWithFreshIdsAndTheTemplatesBytes() throws Exception {
        var tickets = Files.createDirectory(dir.resolve("tickets"));
        var out = dir.resolve("planted.tsv");
        var r = plant(tickets, out, "7");

        assertThat(r.rc()).as(r.err()).isZero();
        var planted = Files.readAllLines(out).stream().map(l -> l.split("\t")).toList();

        assertThat(planted).hasSize(120);
        assertThat(planted.stream().collect(Collectors.groupingBy(c -> c[1], Collectors.counting()))).containsEntry("lost-old", 30L)
                                                                                                         .containsEntry("t-upload", 30L)
                                                                                                         .containsEntry("unsealed", 60L);
        assertThat(planted.stream().map(c -> c[0]).distinct()).hasSize(120).allMatch(id -> id.matches("[0-9a-z]{12}") && !id.equals(TEMPLATE_ID));
        for (var c : planted) {
            var t = tickets.resolve(c[0]);
            var age = ageOf(t);

            assertThat(Files.getLastModifiedTime(t).toMillis() / 1000).as("dir mtime = accept mtime").isEqualTo(NOW - age);
            assertThat(Long.parseLong(c[2])).isEqualTo(age);
            assertThat(t.resolve("accept.json")).content().contains(c[0]).doesNotContain(TEMPLATE_ID);
            assertThat(t.resolve("uploaded")).doesNotExist();
            switch (c[1]) {
                case "lost-old" -> {
                    assertThat(age).isBetween(7 * DAY, 8 * DAY);
                    assertThat(t.resolve("record.json")).content().contains(c[0]).doesNotContain(TEMPLATE_ID);
                    assertThat(t.resolve("record.durable")).exists();
                    assertThat(Files.readAllBytes(t.resolve("archive.tar"))).isEqualTo(Files.readAllBytes(dir.resolve("template").resolve(TEMPLATE_ID).resolve("archive.tar")));
                }
                case "t-upload" -> {
                    assertThat(age).isEqualTo(1800);
                    assertThat(t.resolve("record.json")).exists();
                }
                default -> {
                    assertThat(age).isBetween(0L, 8 * DAY);
                    assertThat(t.resolve("record.json")).doesNotExist();
                    assertThat(t.resolve("record.durable")).doesNotExist();
                    assertThat(t.resolve("archive.tar")).doesNotExist();
                    assertThat(t.resolve("grant.json")).exists();
                }
            }
        }
    }

    @Test
    void theSameSeedPlantsTheSameIdsAndAges() throws Exception {
        var a = dir.resolve("a");
        var b = dir.resolve("b");

        Files.createDirectory(a);
        Files.createDirectory(b);
        assertThat(plant(a, dir.resolve("a.tsv"), "11").rc()).isZero();
        assertThat(plant(b, dir.resolve("b.tsv"), "11").rc()).isZero();
        assertThat(Files.readString(dir.resolve("a.tsv"))).isEqualTo(Files.readString(dir.resolve("b.tsv")));
    }

    @Test
    void plantRefusesATemplateThatIsNotSealed() throws Exception {
        var t = template();

        Files.delete(t.resolve("record.durable"));
        var tickets = Files.createDirectory(dir.resolve("tickets"));
        var r = SoakFixture.py(PLANT, "plant", "--template", t.toString(), "--tickets", tickets.toString(), "--out", dir.resolve("p.tsv").toString(), "--seed", "1", "--now", "5");

        assertThat(r.rc()).isNotZero();
        assertThat(r.err()).contains("record.durable");
        try (var files = Files.list(tickets)) {
            assertThat(files.toList()).as("nothing planted").isEmpty();
        }
    }

    @Test
    void ageSpreadsTheRealPathDirsAndLeavesThePlantedOnesAlone() throws Exception {
        var tickets = Files.createDirectory(dir.resolve("tickets"));
        var planted = dir.resolve("planted.tsv");

        assertThat(plant(tickets, planted, "3").rc()).isZero();
        var plantedMtimes = new ArrayList<Long>();

        for (var l : Files.readAllLines(planted)) {
            plantedMtimes.add(Files.getLastModifiedTime(tickets.resolve(l.split("\t")[0])).toMillis());
        }
        var real = new ArrayList<String>();

        for (int i = 0; i < 700; i++) {
            var id = String.format("real%08d", i);
            var t = Files.createDirectory(tickets.resolve(id));

            Files.writeString(t.resolve("accept.json"), "{}");
            real.add(id);
        }
        var unacked = dir.resolve("unacked.txt");

        Files.write(unacked, real.subList(0, 20));
        var r = SoakFixture.py(PLANT, "age", "--tickets", tickets.toString(), "--planted", planted.toString(), "--unacked", unacked.toString(), "--old", "600", "--seed", "5", "--now", Long.toString(NOW), "--out", dir.resolve("aged.tsv").toString());

        assertThat(r.rc()).as(r.err()).isZero();
        var past = 0;
        var unackedMax = 0L;

        for (int i = 0; i < 700; i++) {
            var age = ageOf(tickets.resolve(real.get(i)));

            assertThat(Files.getLastModifiedTime(tickets.resolve(real.get(i))).toMillis() / 1000).isEqualTo(NOW - age);
            if (i < 20) {
                unackedMax = Math.max(unackedMax, age);
                assertThat(age).isBetween(0L, 8 * DAY);
            } else if (age >= 7 * DAY) {
                past++;
                assertThat(age).isLessThanOrEqualTo(8 * DAY);
            } else {
                assertThat(age).isGreaterThanOrEqualTo(0);
            }
        }
        assertThat(past).as("exactly --old settled dirs are past the 7 day limit").isEqualTo(600);
        var after = new ArrayList<Long>();

        for (var l : Files.readAllLines(planted)) {
            after.add(Files.getLastModifiedTime(tickets.resolve(l.split("\t")[0])).toMillis());
        }
        assertThat(after).isEqualTo(plantedMtimes);
        assertThat(Files.readAllLines(dir.resolve("aged.tsv"))).hasSize(700);
    }
}
