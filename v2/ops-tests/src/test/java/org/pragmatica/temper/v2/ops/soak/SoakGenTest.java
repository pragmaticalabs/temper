package org.pragmatica.temper.v2.ops.soak;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `soak-gen` (soak-design 2): `trace` (archive rows to the trace TSV, no owner names), `plan` (trace rows to sleeper tickets, 2.3, plus the
/// special rows of 2.4), `fixture` (builds the soak-sleeper repo), and `run` (submits through the `temper` CLI on PATH: no test seam).
class SoakGenTest {
    static final Path GEN = SoakFixture.script("soak-gen");

    @TempDir
    Path dir;

    private static List<String[]> rows(String out) {
        return out.lines().filter(l -> !l.isBlank() && !l.startsWith("#")).map(l -> l.split("\t", -1)).toList();
    }

    @Test
    void theScriptAndItsFixtureAreInTheRepo() {
        assertThat(GEN).isRegularFile();
        assertThat(GEN.toFile().canExecute()).isTrue();
        assertThat(SoakFixture.SOAK.resolve("soak-sleeper")).isDirectory();
        assertThat(SoakFixture.SOAK.resolve("soak-trace-20261201.tsv")).isRegularFile();
    }

    @Test
    void traceKeepsOffsetDurationClassAndLaneAndNeverAnOwnerName() throws Exception {
        var raw = String.join("\n",
                              "alice-secret\t1010\t1010\t1070\tfinished\t0\t0",
                              "bob-secret\t1020\t1022\t1040\tfinished\t1\t0",
                              "alice-secret\t1030\t1031\t1100\tfinished\t19\t0",
                              "carol-secret\t1040\t1041\t1050\tfinished\t143\t0",
                              "bob-secret\t1050\t-\t1055\tcancelled\t-\t0",
                              "dave-secret\t1060\t1061\t1090\tabandoned\t-\t0",
                              "before-the-day\t5\t6\t9\tfinished\t0\t0",
                              "after-the-day\t99999\t99999\t99999\tfinished\t0\t0",
                              "");
        var r = SoakFixture.py(GEN, Map.of(), raw, "trace", "--t0", "1000");

        assertThat(r.rc()).as(r.err()).isZero();
        assertThat(r.out()).doesNotContain("secret").doesNotContain("alice").doesNotContain("before").doesNotContain("after");
        assertThat(r.out().lines().filter(l -> l.startsWith("#")).collect(Collectors.joining("\n"))).contains("soak-a-data").contains("soak-gen trace");
        var table = rows(r.out()).stream().map(c -> String.join(",", c)).toList();

        assertThat(table).containsExactly("10,60,pass,0", "20,18,fail,1", "30,69,bound,0", "40,9,cancel,2", "50,5,cancel,1", "60,29,abandoned,3");
    }

    @Test
    void planMapsEachClassToASleeperPerTheDesignTable() throws Exception {
        var trace = dir.resolve("trace.tsv");

        Files.writeString(trace,
                          "# test trace\n120\t600\tpass\t3\n240\t12\tpass\t1\n360\t120\tfail\t2\n600\t240\tbound\t4\n720\t120\tcancel\t5\n840\t240\tabandoned\t6\n");
        var r = SoakFixture.py(GEN, "plan", "--trace", trace.toString(), "--k", "12", "--f", "5");

        assertThat(r.rc()).as(r.err()).isZero();
        // columns: row at_s kind class outcome ms deadline_s mem_mb cancel_after_s kill_after_s lane
        var byClass = rows(r.out()).stream().collect(Collectors.groupingBy(c -> c[2] + ":" + c[3]));
        var pass = byClass.get("ticket:pass");
        var first = pass.stream().filter(c -> c[1].equals("10.0")).findFirst().orElseThrow();

        assertThat(first[4]).isEqualTo("pass");
        assertThat(first[5]).isEqualTo("45000");
        assertThat(first[10]).isEqualTo("soak-lane-03");
        assertThat(pass.stream().filter(c -> c[1].equals("20.0")).findFirst().orElseThrow()[5]).as("a floored row sleeps 0").isEqualTo("0");
        var fail = byClass.get("ticket:fail").getFirst();

        assertThat(fail[4]).isEqualTo("fail");
        assertThat(fail[5]).isEqualTo("5000");
        var bound = byClass.get("ticket:bound").getFirst();

        assertThat(bound[4]).isEqualTo("pass");
        assertThat(bound[6]).as("deadline = d/k + 30 s").isEqualTo("50");
        assertThat(bound[5]).as("sleeps twice its deadline").isEqualTo("100000");
        var cancel = byClass.get("ticket:cancel").getFirst();

        assertThat(cancel[8]).isEqualTo("10.0");
        assertThat(Long.parseLong(cancel[5])).as("still running when cancelled").isGreaterThan(10_000L);
        assertThat(byClass.get("ticket:abandoned").getFirst()[9]).as("kill at d/k/2").isEqualTo("10.0");
        // 2.4: the special rows
        assertThat(byClass.get("ticket:child").stream().map(c -> c[1]).toList()).containsExactly("1200", "2400", "3600", "4800", "6000", "6600");
        assertThat(byClass.get("ticket:child")).allMatch(c -> c[4].equals("child"));
        assertThat(byClass.get("ticket:dmax")).hasSize(5).allMatch(c -> c[1].equals("1800") && Long.parseLong(c[6]) > 21600);
        assertThat(byClass.get("ticket:oom")).hasSize(3).allMatch(c -> c[1].equals("3000") && c[4].equals("oom"));
        assertThat(byClass.get("ticket:hold")).hasSize(4).allMatch(c -> c[1].equals("4200") && Long.parseLong(c[7]) > 0);
        assertThat(byClass.get("event:agent_kill")).hasSize(1).allMatch(c -> c[1].equals("3600"));
        assertThat(byClass.get("event:outage")).hasSize(1).allMatch(c -> c[1].equals("4500"));
    }

    @Test
    void planWithADmaxBelowTheCeilingWritesItIntoEveryUnboundRow_soNoRowExceedsIt() throws Exception {
        var trace = dir.resolve("trace.tsv");

        Files.writeString(trace, "# test trace\n120\t600\tpass\t3\n360\t120\tfail\t2\n720\t120\tcancel\t5\n840\t240\tabandoned\t6\n");
        var r = SoakFixture.py(GEN, "plan", "--trace", trace.toString(), "--dmax-s", "1800");

        assertThat(r.rc()).as(r.err()).isZero();
        var tickets = rows(r.out()).stream().filter(c -> c[2].equals("ticket") && !c[3].equals("dmax")).toList();

        assertThat(tickets).isNotEmpty().allMatch(c -> !c[6].isEmpty(), "every ticket row carries a deadline");
        assertThat(tickets).allMatch(c -> Long.parseLong(c[6]) <= 1800, "no deadline above --dmax-s");
        assertThat(tickets.stream().filter(c -> c[3].equals("pass") || c[3].equals("oom") || c[3].equals("child")).toList()).allMatch(c -> c[6].equals("1800"));
    }

    @Test
    void aBoundRowWhoseDeadlinePlus30ExceedsDmax_isCappedAtDmax() throws Exception {
        var trace = dir.resolve("trace.tsv");

        Files.writeString(trace, "# test trace\n120\t24000\tbound\t4\n");
        var r = SoakFixture.py(GEN, "plan", "--trace", trace.toString(), "--k", "12", "--dmax-s", "1800");

        assertThat(r.rc()).as(r.err()).isZero();
        var bound = rows(r.out()).stream().filter(c -> c[2].equals("ticket") && c[3].equals("bound")).toList();

        assertThat(bound).hasSize(1);
        assertThat(Long.parseLong(bound.getFirst()[6])).as("d/k + 30 = 2030 is capped").isEqualTo(1800);
    }

    @Test
    void theCommittedTraceIs790Rows27LanesAndTheDay() throws Exception {
        var text = Files.readString(SoakFixture.SOAK.resolve("soak-trace-20261201.tsv"));
        var table = rows(text);

        assertThat(table).hasSize(790);
        assertThat(table.stream().map(c -> c[3]).distinct()).hasSize(27);
        assertThat(table).allMatch(c -> c.length == 4 && Double.parseDouble(c[0]) >= 0 && Double.parseDouble(c[0]) < 86400);
        assertThat(table.stream().filter(c -> c[2].equals("cancel"))).hasSize(14);
        assertThat(table.stream().filter(c -> c[2].equals("bound"))).hasSize(2);
        assertThat(table.stream().filter(c -> c[2].equals("abandoned"))).hasSize(1);
        assertThat(table.stream().filter(c -> c[2].equals("fail"))).hasSize(511);
        assertThat(text.lines().filter(l -> l.startsWith("#")).collect(Collectors.joining("\n"))).contains("soak-gen trace --t0 1796083200").contains("soak-a-data/cloudbb-9.tsv");
    }

    @Test
    void fixtureBuildsAOneCommitRepoWithTheSleeperTestAndTheSurefireMapping() throws Exception {
        var committed = SoakFixture.SOAK.resolve("soak-sleeper");

        try (var files = Files.walk(committed)) {
            assertThat(files.map(p -> p.getFileName().toString())).doesNotContain(".git");
        }
        var repo = dir.resolve("sleeper");
        var r = SoakFixture.py(GEN, "fixture", repo.toString());

        assertThat(r.rc()).as(r.err()).isZero();
        assertThat(repo.resolve("pom.xml")).content().contains("${soak.ms}").contains("${soak.outcome}").contains("systemPropertyVariables");
        assertThat(repo.resolve("jbct.toml")).isRegularFile();
        try (var files = Files.walk(repo)) {
            assertThat(files.map(p -> p.getFileName().toString())).contains("SoakSleepTest.java");
        }
        for (var q : List.of(List.of("gc.auto", "0"), List.of("maintenance.auto", "false"), List.of("gc.autoDetach", "false"))) {
            assertThat(SoakFixture.launch(List.of("git", "-C", repo.toString(), "config", "--get", q.get(0)), Map.of(), null).out().trim())
                .as("<<soak fixture " + q.get(0) + ">>").isEqualTo(q.get(1));
        }
        var log = SoakFixture.launch(List.of("git", "-C", repo.toString(), "log", "--oneline"), Map.of(), null);

        assertThat(log.out().lines().filter(l -> !l.isBlank())).hasSize(1);
        assertThat(SoakFixture.launch(List.of("git", "-C", repo.toString(), "status", "--porcelain"), Map.of(), null).out()).isEmpty();
    }

    @Test
    void runSubmitsThroughTheCliOnPathAndRecordsEveryAnswer() throws Exception {
        var bin = Files.createDirectory(dir.resolve("bin"));
        var log = dir.resolve("cli.log");
        var fake = bin.resolve("temper");

        Files.writeString(fake,
                          """
                          #!/bin/sh
                          echo "$@" >> "$FAKE_LOG"
                          case "$1" in
                            build) case "$*" in *"--deadline 10000"*) echo "refused: deadline above D_max" >&2; exit 30;; esac
                                   echo "ticket fake$$" ;;
                            cancel) echo cancelled ;;
                            wait) echo done ;;
                          esac
                          """);
        assertThat(fake.toFile().setExecutable(true)).isTrue();
        var plan = dir.resolve("plan.tsv");

        Files.writeString(plan,
                          "1\t1\tticket\tpass\tpass\t45000\t\t\t\t\tsoak-lane-03\n"
                          + "2\t2\tticket\tcancel\tpass\t90000\t\t\t4\t\tsoak-lane-05\n"
                          + "3\t3\tticket\tdmax\tpass\t0\t600000\t\t\t\tsoak-lane-07\n");
        var raw = Files.createDirectory(dir.resolve("raw"));
        var r = SoakFixture.py(GEN,
                               Map.of("PATH", bin + ":/usr/bin:/bin", "FAKE_LOG", log.toString()),
                               null,
                               "run", "--plan", plan.toString(), "--src", "/srv/sleeper", "--repo", "soak/sleeper", "--raw", raw.toString(), "--speed", "100000");

        assertThat(r.rc()).as(r.err()).isZero();
        var calls = Files.readAllLines(log);

        assertThat(calls).anyMatch(c -> c.startsWith("build --src /srv/sleeper --repo soak/sleeper --lane soak-lane-03")
                                        && c.endsWith("-- -Dsoak.ms=45000 -Dsoak.outcome=pass"));
        assertThat(calls).anyMatch(c -> c.matches("cancel \\S+ --lane soak-lane-05"));
        var submits = rows(Files.readString(raw.resolve("submits.tsv")));

        assertThat(submits).hasSize(3);
        assertThat(submits.stream().filter(c -> c[2].equals("dmax")).findFirst().orElseThrow()).satisfies(c -> {
            assertThat(c[1]).isEqualTo("-");
            assertThat(c[4]).isEqualTo("30");
            assertThat(c[5]).contains("D_max");
        });
        assertThat(submits.stream().filter(c -> c[2].equals("pass")).findFirst().orElseThrow()[1]).startsWith("fake");
    }
}
