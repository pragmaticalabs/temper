package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer.Outcome;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// The accept wire types (S7 WP1, G1/G2): one commit has one key, so the sha is the whole 40 lower-case hex and every way in refuses
/// any other spelling; a verdict is `accept` or `reject`; a post names a positive pull request, a reviewer and a report.
/// Each refusal test first parses the same text made valid (the control), so a parse that fails for another reason cannot pass.
class AcceptWireTest {
    private static final org.pragmatica.json.JsonMapper MAPPER = ProtocolJson.mapper();
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static String post(String pr, String sha, String verdict, String by, String report) {
        return "{\"pr\":" + pr
             + ",\"sha\":" + sha
             + ",\"verdict\":" + verdict
             + ",\"by\":" + by
             + ",\"report\":" + report
             + "}";
    }

    private static String valid() {
        return post("7", "\"" + SHA + "\"", "\"accept\"", "\"rev-1\"", "\"s55/r.md\"");
    }

    @Test
    void aValidPost_parsesToItsParts() {
        var parsed = AcceptPost.parse(valid()).unwrap();

        assertThat(parsed.pr()).isEqualTo(7L);
        assertThat(parsed.sha()).isEqualTo(SHA);
        assertThat(parsed.verdict()).isEqualTo(AcceptVerdict.ACCEPT);
        assertThat(parsed.by()).isEqualTo("rev-1");
        assertThat(parsed.report()).isEqualTo("s55/r.md");
    }

    @Test
    void aShaOfAnotherSpelling_isRefusedByEveryWayIn() {
        assertThat(AcceptPost.parse(valid()).isSuccess()).as("control").isTrue();
        for (var bad : List.of("0123456789ab",
                               SHA.toUpperCase(),
                               SHA + "0",
                               SHA.substring(1),
                               "",
                               " " + SHA,
                               SHA + "\n",
                               "g" + SHA.substring(1))) {
            assertThat(AcceptPost.parse(post("7", "\"" + bad + "\"", "\"accept\"", "\"r\"", "\"p\"")).isFailure()).as("post [%s]",
                                                                                                                      bad)
                      .isTrue();
            assertThat(Accept.sha(bad).isFailure()).as("Accept.sha [%s]", bad).isTrue();
            assertThat(AcceptPost.acceptPost(7, bad, AcceptVerdict.ACCEPT, "r", "p").isFailure()).as("acceptPost [%s]",
                                                                                                     bad)
                      .isTrue();
            assertThat(Accept.accept(7, bad, AcceptVerdict.ACCEPT, "r", "p", Rec.T).isFailure()).as("accept [%s]", bad)
                      .isTrue();
        }

        assertThat(Accept.sha(SHA).unwrap()).as("control of the factory").isEqualTo(SHA);
    }

    @Test
    void aStoredRowWithAShortSha_isNotReadBack() {
        var row = "{\"pr\":7,\"sha\":\"%s\",\"verdict\":\"accept\",\"by\":\"r\",\"report\":\"p\",\"accepted_at\":\"2026-12-02T10:00:00Z\"}";

        assertThat(MAPPER.readString(row.formatted(SHA), Accept.class).isSuccess()).as("control").isTrue();
        assertThat(MAPPER.readString(row.formatted("0123456789ab"), Accept.class).isFailure()).isTrue();
    }

    @Test
    void aPullRequestThatIsNotPositive_isRefused() {
        assertThat(AcceptPost.parse(valid()).isSuccess()).as("control").isTrue();
        for (var bad : List.of("0", "-1", "\"7\"", "7.5", "null", "true")) {
            assertThat(AcceptPost.parse(post(bad, "\"" + SHA + "\"", "\"accept\"", "\"r\"", "\"p\"")).isFailure()).as("pr [%s]",
                                                                                                                      bad)
                      .isTrue();
        }

        assertThat(Accept.pr(0).isFailure()).isTrue();
        assertThat(Accept.pr(-3).isFailure()).isTrue();
        assertThat(Accept.pr(1).isSuccess()).isTrue();
    }

    @Test
    void aVerdictThatIsNotAcceptOrReject_isRefused() {
        assertThat(AcceptPost.parse(valid()).isSuccess()).as("control").isTrue();
        for (var bad : List.of("\"ACCEPT\"", "\"Accept\"", "\"maybe\"", "\"\"", "1", "null", "true")) {
            assertThat(AcceptPost.parse(post("7", "\"" + SHA + "\"", bad, "\"r\"", "\"p\"")).isFailure()).as("verdict [%s]",
                                                                                                             bad)
                      .isTrue();
        }

        assertThat(AcceptPost.parse(post("7", "\"" + SHA + "\"", "\"reject\"", "\"r\"", "\"p\"")).unwrap().verdict()).isEqualTo(AcceptVerdict.REJECT);
        assertThat(AcceptVerdict.acceptVerdict("accept").unwrap()).isEqualTo(AcceptVerdict.ACCEPT);
        assertThat(AcceptVerdict.acceptVerdict("REJECT").isFailure()).isTrue();
    }

    @Test
    void aReviewerOrAReportThatIsBlankOrMissing_isRefused() {
        assertThat(AcceptPost.parse(valid()).isSuccess()).as("control").isTrue();
        for (var bad : List.of("\"\"", "\" \"", "\"\\n\"", "null", "1")) {
            assertThat(AcceptPost.parse(post("7", "\"" + SHA + "\"", "\"accept\"", bad, "\"p\"")).isFailure()).as("by [%s]",
                                                                                                                  bad)
                      .isTrue();
            assertThat(AcceptPost.parse(post("7", "\"" + SHA + "\"", "\"accept\"", "\"r\"", bad)).isFailure()).as("report [%s]",
                                                                                                                  bad)
                      .isTrue();
        }

        assertThat(AcceptPost.parse("{\"pr\":7,\"sha\":\"" + SHA + "\",\"verdict\":\"accept\",\"report\":\"p\"}").isFailure()).as("by missing")
                  .isTrue();
        assertThat(AcceptPost.parse("{\"pr\":7,\"sha\":\"" + SHA + "\",\"verdict\":\"accept\",\"by\":\"r\"}").isFailure()).as("report missing")
                  .isTrue();
        assertThat(AcceptPost.parse("{\"sha\":\"" + SHA + "\",\"verdict\":\"accept\",\"by\":\"r\",\"report\":\"p\"}").isFailure()).as("pr missing")
                  .isTrue();
        assertThat(AcceptPost.parse("not json").isFailure()).isTrue();
        assertThat(AcceptPost.parse("").isFailure()).isTrue();
    }

    @Test
    void aRow_roundTripsAsSnakeCaseJson() {
        var row = Accept.accept(7, SHA, AcceptVerdict.REJECT, "rev-1", "s55/r.md", Rec.T).unwrap();
        var json = MAPPER.writeAsString(row).unwrap();

        assertThat(json).isEqualTo("{\"pr\":7,\"sha\":\"" + SHA
                                  + "\",\"verdict\":\"reject\",\"by\":\"rev-1\",\"report\":\"s55/r.md\",\"accepted_at\":\"2026-12-02T10:00:00Z\"}");
        assertThat(MAPPER.readString(json, Accept.class).unwrap()).isEqualTo(row);
    }

    @Test
    void anAnswer_roundTripsForEveryOutcome_andRefusesAnUnknownOne() {
        var row = Accept.accept(7, SHA, AcceptVerdict.ACCEPT, "rev-1", "s55/r.md", Rec.T).unwrap();

        for (var outcome : Outcome.values()) {
            var answer = AcceptAnswer.acceptAnswer(outcome, row);
            var json = MAPPER.writeAsString(answer).unwrap();

            assertThat(json).startsWith("{\"outcome\":\"" + outcome.text() + "\",\"accept\":{\"pr\":7");
            assertThat(MAPPER.readString(json, AcceptAnswer.class).unwrap()).isEqualTo(answer);
        }

        var json = MAPPER.writeAsString(AcceptAnswer.acceptAnswer(Outcome.WRITTEN, row)).unwrap();

        assertThat(MAPPER.readString(json.replace("written", "updated"), AcceptAnswer.class).isFailure()).isTrue();
    }
}
