package org.pragmatica.temper.v2.temperd.fleet;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (CTO ruling on #238): a refused poll's `400` problem `detail` names the intake bound (measure, found, limit; pinned in
/// `LocalAlarmsBoundedAtIntakeHttpTest`) and NOTHING ELSE of the cause: a body that is no poll keeps the generic detail. Breaking input: a
/// body that is malformed or of the wrong type and carries a marker; the JSON read failure that refuses it quotes fragments of the body,
/// and the marker must not appear anywhere in the answer, so the detail is not a mirror of what the agent sent.
class PollRefusalDetailQuotesNoBodyHttpTest extends FleetTestBase {
    private static final String MARKER = "ZQXMARKER9";

    private void refusedWithGenericDetail(String body) throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_B, 5, 1000);

        var response = pollRaw(HOST_B, body);

        assertThat(response.statusCode()).as("body: " + response.body()).isEqualTo(400);
        assertThat(response.body()).as("no byte of the poll body is quoted back").doesNotContain(MARKER);
        assertThat(json(response.body()).path("detail").asString("")).isEqualTo("Bad Request");
    }

    @Test
    void aTruncatedBody_isRefusedWithTheGenericDetail_noMarkerQuoted() throws Exception {
        refusedWithGenericDetail("{\"epoch\": 1, \"marker\": \"" + MARKER);
    }

    @Test
    void aWrongTypedField_isRefusedWithTheGenericDetail_noMarkerQuoted() throws Exception {
        refusedWithGenericDetail("{\"epoch\": \"" + MARKER + "\"}");
    }
}
