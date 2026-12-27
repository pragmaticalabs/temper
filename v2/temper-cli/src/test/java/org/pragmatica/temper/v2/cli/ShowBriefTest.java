package org.pragmatica.temper.v2.cli;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper show <id> --brief` prints ONE line of at most 600 characters from the same JSON body `show` prints (C-BUILDS-1221 T5):
/// the id, state, verdict and counts always survive; failure messages, mutate rows and failure entries are what gives way.
class ShowBriefTest {
    private static final String COUNTS = """
        "counts":{"surefire":{"testcases":120,"failed":%d,"skipped":3},"failsafe":{"testcases":8,"failed":0,"skipped":0}}""";

    private static String sealed(String verdict, String cause, String record) {
        return """
            {"id":"t10000000000","state":"SEALED","lane":"wt5","last_seq":9,"priority":0,"submitted_at":"2026-12-21T10:00:00Z",\
            "deadline":"2026-12-21T12:00:00Z","budget":4,"source":"s","spec":null,"extra":{"a":1},\
            "verdict":"%s","cause":"%s","record":%s}""".formatted(verdict, cause, record);
    }

    private static String detail(String className, String method, String message) {
        return "{\"class_name\":\"%s\",\"method\":\"%s\",\"message\":\"%s\"}".formatted(className, method, message);
    }

    private static String record(int failed, String details, int total, String extra) {
        return "{" + COUNTS.formatted(failed)
               + ",\"summary\":{\"failures\":[],\"first_error\":\"\",\"failure_details\":[" + details + "],\"failures_total\":" + total
               + "}" + extra + "}";
    }

    private static Cli.Answer brief(String body, String... more) {
        var args = new java.util.ArrayList<>(List.of("show", "t10000000000", "--brief"));

        args.addAll(List.of(more));

        return Cli.run(args, Result.success(env(body)));
    }

    @Test
    void passed_isOneLineWithCounts() {
        var answer = brief(sealed("PASSED", "none", record(0, "", 0, "")));

        assertThat(answer.code()).isEqualTo(0);
        assertThat(answer.out()).isEqualTo("t10000000000 SEALED PASSED sf 120/0/3 fs 8/0/0\n");
    }

    /// #577: the verdict stands, but nobody could look for a memory kill, and the line says so.
    @Test
    void aRunWhoseWindowCouldNotBeRead_keepsItsVerdictAndSaysSo() {
        var unreadable = brief(sealed("PASSED", "none", record(0, "", 0, ",\"rc\":0,\"window\":\"unreadable\"")));
        var quiet = brief(sealed("PASSED", "none", record(0, "", 0, ",\"rc\":0,\"window\":\"none\"")));

        assertThat(unreadable.out()).isEqualTo("t10000000000 SEALED PASSED sf 120/0/3 fs 8/0/0 (window unreadable)\n");
        assertThat(quiet.out()).isEqualTo("t10000000000 SEALED PASSED sf 120/0/3 fs 8/0/0\n");
    }

    private static String killed(String window) {
        return ",\"window\":\"" + window + "\",\"deltas\":{\"own_oom_kill\":2,\"dep_oom_kill\":0}";
    }

    /// #577: a failed test keeps its verdict beside a kill, and the line names both, whatever window the kill fell in.
    @Test
    void aFailedTestBesideAKill_namesTheTestAndTheKillWithItsWindow() {
        var failed = detail("org.x.FooTest", "bar", "boom");

        for (var window : List.of("other", "none", "unreadable")) {
            assertThat(brief(sealed("FAILED(tests)", "product", record(1, failed, 1, killed(window)))).out())
                .isEqualTo("t10000000000 SEALED FAILED(tests)(product) sf 120/1/3 fs 8/0/0 (memory kills inside: 2, window " + window + ") | FooTest#bar: boom\n");
        }

        assertThat(brief(sealed("FAILED(oom)", "oom-own", record(1, failed, 1, killed("own")))).out()).contains("FAILED(oom)(oom-own)", "(memory kills inside: 2, window own)", "FooTest#bar: boom");
    }

    private static String sealedOfKind(String kind, String verdict, String record) {
        return sealed(verdict, "none", record).replace("\"spec\":null", "\"spec\":{\"kind\":\"" + kind + "\",\"args\":[\"ops/check.sh\"]}");
    }

    /// #550: a script reports no tests, so zero counts would read as a run that tested nothing.
    @Test
    void aBookingBelowAsked_isPrintedBesideWhatWasAsked() {
        var body = sealed("PASSED", "none", record(0, "", 0, ""));
        var booked = body.substring(0, body.lastIndexOf('}')) + ",\"budget\":" + (3L << 30) + ",\"asked\":" + (8L << 30) + "}";

        assertThat(brief(booked).out()).isEqualTo("t10000000000 SEALED PASSED sf 120/0/3 fs 8/0/0 booked 3.0 of 8.0 GiB asked\n");
    }

    @Test
    void passedScript_saysNoTestCountsAreExpected() {
        var answer = brief(sealedOfKind("script", "PASSED", record(0, "", 0, ",\"rc\":0")));

        assertThat(answer.out()).isEqualTo("t10000000000 SEALED PASSED (script: no test counts expected)\n");
    }

    @Test
    void failedScript_namesItsExitCode_andSaysNoTestCountsAreExpected() {
        var answer = brief(sealedOfKind("script", "FAILED(rc)", record(0, "", 0, ",\"rc\":37")));

        assertThat(answer.out()).isEqualTo("t10000000000 SEALED FAILED(rc) exit 37 (script: no test counts expected)\n");
    }

    @Test
    void aScriptThatNeverExited_namesNoExitCode() {
        var answer = brief(sealedOfKind("script", "FAILED(timeout)", record(0, "", 0, ",\"rc\":null")));

        assertThat(answer.out()).isEqualTo("t10000000000 SEALED FAILED(timeout) (script: no test counts expected)\n");
    }

    @Test
    void theOtherKinds_keepTheirCounts_andNameNoExitCode() {
        for (var kind : List.of("build", "mutate", "exec")) {
            assertThat(brief(sealedOfKind(kind, "FAILED(rc)", record(0, "", 0, ",\"rc\":37"))).out()).as(kind)
                                                                                              .isEqualTo("t10000000000 SEALED FAILED(rc) sf 120/0/3 fs 8/0/0\n");
        }
    }

    @Test
    void failedWithFiveFailures_showsThreeAndCountsTheRest() {
        var details = IntStream.rangeClosed(1, 5)
                               .mapToObj(i -> detail("org.acme.deep.Thing" + i + "Test", "m" + i, "boom " + i))
                               .collect(Collectors.joining(","));
        var answer = brief(sealed("FAILED(tests)", "product", record(5, details, 5, "")));

        assertThat(answer.out()).isEqualTo("t10000000000 SEALED FAILED(tests)(product) sf 120/5/3 fs 8/0/0"
                                           + " | Thing1Test#m1: boom 1; Thing2Test#m2: boom 2; Thing3Test#m3: boom 3; +2 more\n");
    }

    @Test
    void lostWithACause_showsTheCauseAfterTheVerdict() {
        var answer = brief(sealed("LOST(host-oom)", "oom", record(0, "", 0, "")));

        assertThat(answer.out()).isEqualTo("t10000000000 SEALED LOST(host-oom)(oom) sf 120/0/3 fs 8/0/0\n");
    }

    /// The cut verdict no longer shows the cause that stood past the cut, so the cause is appended.
    @Test
    void aCauseCutOffTheEndOfALongVerdict_isStillShown() {
        var verdict = "V".repeat(70) + "(oom)";
        var answer = brief(sealed(verdict, "oom", record(0, "", 0, "")));

        assertThat(answer.out()).contains("V".repeat(60) + "…(oom) sf 120/0/3");
    }

    @Test
    void mutateWithNineRows_isCutToRowsThatFitWithAKCount() {
        var rows = IntStream.rangeClosed(1, 9)
                            .mapToObj(i -> "\"m" + i + "\":\"" + (i % 2 == 0 ? "SURVIVED" : "RED") + "\"")
                            .collect(Collectors.joining(","));
        var answer = brief(sealed("PASSED", "none", record(0, "", 0, ",\"mutate\":{\"rows\":{" + rows + "}}")));

        assertThat(answer.out()).isEqualTo("t10000000000 SEALED PASSED sf 120/0/3 fs 8/0/0"
                                           + " | mut m1=RED m2=SURVIVED m3=RED m4=SURVIVED m5=RED m6=SURVIVED m7=RED m8=SURVIVED m9=RED\n");
    }

    /// #539: `temper show` lists a killed mutant's killers right after its outcome; a survivor and a record without `killers` show none.
    @Test
    void mutateKillers_areShownAfterTheirRow_andARecordWithoutThemIsUnchanged() {
        var rows = "\"m1\":\"RED\",\"m2\":\"SURVIVED\"";
        var with = brief(sealed("PASSED", "none", record(0, "", 0, ",\"mutate\":{\"rows\":{" + rows + "},\"killers\":{\"m1\":[\"a.A#t\",\"b.B#u\"],\"m2\":[]}}")));
        var without = brief(sealed("PASSED", "none", record(0, "", 0, ",\"mutate\":{\"rows\":{" + rows + "}}")));

        assertThat(with.out()).endsWith(" | mut m1=RED[a.A#t,b.B#u] m2=SURVIVED\n");
        assertThat(without.out()).endsWith(" | mut m1=RED m2=SURVIVED\n");
    }

    @Test
    void fiftyFailuresOfOneKiB_stayWithin600CharsAndKeepIdVerdictAndCounts() {
        var message = "x".repeat(1000);
        var details = IntStream.rangeClosed(1, 50)
                               .mapToObj(i -> detail("a.b.C" + i + "Test", "m" + i, message))
                               .collect(Collectors.joining(","));
        var line = brief(sealed("FAILED(tests)", "product", record(50, details, 50, ""))).out();

        assertThat(line).hasSizeLessThanOrEqualTo(601).endsWith("\n");
        assertThat(line.strip()).doesNotContain("\n")
                                .startsWith("t10000000000 SEALED FAILED(tests)(product) sf 120/50/3 fs 8/0/0")
                                .contains("C1Test#m1: " + "x".repeat(120) + "…")
                                .contains("+47 more");
    }

    @Test
    void failureEntriesThatCannotFit_giveWayFromTheEndAndTheRestIsCounted() {
        var details = IntStream.rangeClosed(1, 50)
                               .mapToObj(i -> detail("a.b.C" + i + "Test", "m" + "z".repeat(100) + i, "y".repeat(120)))
                               .collect(Collectors.joining(","));
        var line = brief(sealed("FAILED(tests)", "product", record(50, details, 50, ""))).out();

        assertThat(line).hasSizeLessThanOrEqualTo(601)
                        .startsWith("t10000000000 SEALED FAILED(tests)(product) sf 120/50/3 fs 8/0/0 | C1Test#m")
                        .contains("C2Test#m")
                        .doesNotContain("C3Test")
                        .endsWith("+48 more\n");
    }

    @Test
    void mutateRowsThatCannotFit_areDroppedFromTheEndWithAKCount() {
        var rows = IntStream.rangeClosed(1, 80)
                            .mapToObj(i -> "\"mutant-%02d\":\"SURVIVED\"".formatted(i))
                            .collect(Collectors.joining(","));
        var line = brief(sealed("PASSED", "none", record(0, "", 0, ",\"mutate\":{\"rows\":{" + rows + "}}"))).out();

        assertThat(line).hasSizeLessThanOrEqualTo(601)
                        .startsWith("t10000000000 SEALED PASSED sf 120/0/3 fs 8/0/0 | mut mutant-01=SURVIVED mutant-02=SURVIVED ")
                        .matches("(?s).* \\+\\d+ rows\\n");
        assertThat(line).doesNotContain("mutant-80=");
    }

    @Test
    void aMessageWithANewlineAndNonAscii_keepsItsFirstLineAndCountsCharsNotBytes() {
        var message = "первая строка " + "я".repeat(150) + "\\nsecond line";
        var line = brief(sealed("FAILED(tests)", "product", record(1, detail("a.b.CTest", "m", message), 1, ""))).out();

        assertThat(line).contains("CTest#m: первая строка " + "я".repeat(120 - "первая строка ".length() ) + "…")
                        .doesNotContain("second line");
        assertThat(line.strip()).doesNotContain("\n");
    }

    @Test
    void waiting_printsLaneAndSubmittedAt() {
        var body = "{\"id\":\"t10000000000\",\"state\":\"WAITING\",\"lane\":\"wt5\",\"submitted_at\":\"2026-12-21T10:00:00Z\",\"record\":null}";

        assertThat(brief(body).out()).isEqualTo("t10000000000 WAITING lane=wt5 submitted 2026-12-21T10:00:00Z\n");
    }

    private static int points(String line) {
        return line.strip().codePointCount(0, line.strip().length());
    }

    private static boolean wellFormed(String line) {
        return new String(line.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).equals(line);
    }

    @Test
    void oneOversizedMethodName_withAllFailuresDropped_stillFitsIn600CodePoints() {
        var details = detail("a.b.CTest", "m".repeat(2000), "boom");
        var line = brief(sealed("FAILED(tests)", "product", record(1, details, 1, ""))).out();

        assertThat(points(line)).isLessThanOrEqualTo(600);
        assertThat(line).startsWith("t10000000000 SEALED FAILED(tests)(product) sf 120/1/3 fs 8/0/0");
    }

    @Test
    void anOversizedCause_isCutAndTheLineKeepsIdVerdictAndCounts() {
        var line = brief(sealed("LOST(host-oom)", "c".repeat(2000), record(0, "", 0, ""))).out();

        assertThat(points(line)).isLessThanOrEqualTo(600);
        assertThat(line).startsWith("t10000000000 SEALED LOST(host-oom)(")
                        .contains("…) sf 120/0/3 fs 8/0/0");
    }

    @Test
    void aNullElementInFailureDetails_isSkipped() {
        var line = brief(sealed("FAILED(tests)", "product", record(1, "null," + detail("a.b.CTest", "m", "boom"), 1, ""))).out();

        assertThat(line).isEqualTo("t10000000000 SEALED FAILED(tests)(product) sf 120/1/3 fs 8/0/0 | CTest#m: boom\n");
    }

    @Test
    void aNullVerdict_printsNoVerdictButKeepsTheCounts() {
        var body = "{\"id\":\"t10000000000\",\"state\":\"SEALED\",\"verdict\":null,\"cause\":null,\"record\":{" + COUNTS.formatted(0) + "}}";

        assertThat(brief(body).out()).isEqualTo("t10000000000 SEALED sf 120/0/3 fs 8/0/0\n");
    }

    @Test
    void anEmptyRecord_printsTheVerdictAndNoCounts() {
        assertThat(brief(sealed("PASSED", "none", "{}")).out()).isEqualTo("t10000000000 SEALED PASSED\n");
    }

    @Test
    void anEmojiAtTheMessageCutPoint_isNeverSplit() {
        var message = "a".repeat(119) + "😀😀tail";
        var line = brief(sealed("FAILED(tests)", "product", record(1, detail("a.b.CTest", "m", message), 1, ""))).out();

        assertThat(wellFormed(line)).isTrue();
        assertThat(line).contains("CTest#m: " + "a".repeat(119) + "😀…");
    }

    @Test
    void anEmojiAtTheCauseCutPoint_isNeverSplit() {
        var line = brief(sealed("LOST(host-oom)", "😀".repeat(1000), record(0, "", 0, ""))).out();

        assertThat(wellFormed(line)).isTrue();
        assertThat(points(line)).isLessThanOrEqualTo(600);
    }

    @Test
    void fiftyFailuresWithALargeMutateBlock_stayWithin600CodePoints() {
        var details = IntStream.rangeClosed(1, 50)
                               .mapToObj(i -> detail("a.b.C" + i + "Test", "m" + i, "x".repeat(1000)))
                               .collect(Collectors.joining(","));
        var rows = IntStream.rangeClosed(1, 80)
                            .mapToObj(i -> "\"mutant-%02d\":\"SURVIVED\"".formatted(i))
                            .collect(Collectors.joining(","));
        var line = brief(sealed("FAILED(tests)", "product", record(50, details, 50, ",\"mutate\":{\"rows\":{" + rows + "}}"))).out();

        assertThat(points(line)).isLessThanOrEqualTo(600);
        assertThat(line).startsWith("t10000000000 SEALED FAILED(tests)(product) sf 120/50/3 fs 8/0/0");
    }

    @Test
    void running_printsLaneAndSubmittedAt() {
        var body = "{\"id\":\"t10000000000\",\"state\":\"RUNNING\",\"lane\":\"wt5\",\"submitted_at\":\"2026-12-21T10:00:00Z\",\"record\":null}";

        assertThat(brief(body).out()).isEqualTo("t10000000000 RUNNING lane=wt5 submitted 2026-12-21T10:00:00Z\n");
    }

    @Test
    void sealedWithNoVerdictAndNoRecord_printsNoPlaceholders() {
        var body = "{\"id\":\"t10000000000\",\"state\":\"SEALED\"}";

        assertThat(brief(body).out()).isEqualTo("t10000000000 SEALED\n");
    }

    @Test
    void briefWithJson_isUsage() {
        var answer = brief(sealed("PASSED", "none", record(0, "", 0, "")), "--json");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.out()).isEmpty();
        assertThat(answer.err()).contains("--brief").contains("--json");
    }

    private static Env env(String body) {
        return Env.env(new Serving(body),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("a plain verb never polls");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               throw new AssertionError("a plain verb never polls");
                           }
                       },
                       () -> Instant.parse("2026-12-21T10:00:00Z"),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       (_, _) -> {
                           throw new AssertionError("a plain verb bundles nothing");
                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }

    private record Serving(String body) implements Wire {
        @Override
        public Result<String> show(String ticketId) {
            return Result.success(body);
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            throw new AssertionError("show reads one route");
        }

        @Override
        public Result<String> lane(String lane) {
            throw new AssertionError("show reads one route");
        }

        @Override
        public Result<String> hosts() {
            throw new AssertionError("show reads one route");
        }

        @Override
        public Result<String> alarmsServed() {
            throw new AssertionError("show reads one route");
        }

        @Override
        public Result<String> reports(String ticketId) {
            throw new AssertionError("no reports are read here");
        }

        @Override
        public Result<String> log(String ticketId) {
            throw new AssertionError("show reads one route");
        }

        @Override
        public Result<String> booking(String mode, String cause) {
            return Result.success("{}");
        }

        @Override
        public Result<String> smallSlot(String host, String set, String cause) {
            return Result.success("{}");
        }

        @Override
        public Result<String> memoryLimit(String host, String gib, String cause) {
            return smallSlot(host, gib, cause);
        }

        @Override
        public Result<String> repos() {
            return hosts();
        }

        @Override
        public Result<String> addRepo(String name, String url, String cause) {
            return smallSlot(name, url, cause);
        }

        @Override
        public Result<String> removeRepo(String name, String cause) {
            return smallSlot(name, "", cause);
        }

        @Override
        public Result<String> overbook(String host, String percent, Option<String> jobs, String cause) {
            return Result.success("{}");
        }

        @Override
        public Result<String> cancel(String ticketId, String lane) {
            throw new AssertionError("show reads one route");
        }

        @Override
        public Result<String> upload(byte[] bundle) {
            throw new AssertionError("show reads one route");
        }

        @Override
        public Result<String> submit(String body) {
            throw new AssertionError("show reads one route");
        }
    }
}
