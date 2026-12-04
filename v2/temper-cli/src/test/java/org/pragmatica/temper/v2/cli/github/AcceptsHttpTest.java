package org.pragmatica.temper.v2.cli.github;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.gate.AcceptsError;
import org.pragmatica.temper.v2.cli.adapter.AcceptsHttp;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H1;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H2;
import static org.pragmatica.temper.v2.cli.github.Gates.PR;
import static org.pragmatica.temper.v2.cli.github.Gates.row;

/// The accepts client against a fake controller: the key is the whole (pr, sha) and travels in X-API-Key, a 409 is an answer, and anything
/// the controller says that is not a row is a typed error with its own exit code, never an absent row (so never a GO).
class AcceptsHttpTest {
    private static final String KEY = "k-1";

    private static AcceptsHttp client(FakeController controller) {
        return AcceptsHttp.acceptsHttp(controller.url(), KEY, Duration.ofSeconds(5));
    }

    private static String json(Object value) {
        return ProtocolJson.mapper().writeAsString(value).unwrap();
    }

    private static AcceptsError error(Result<?> result) {
        var holder = new AcceptsError[1];

        result.onFailure(cause -> holder[0] = (AcceptsError) cause);
        return holder[0];
    }

    @Test
    void find_asksForTheWholeKeyWithTheKey_andReadsTheRow() {
        var stored = row(PR, H1, AcceptVerdict.ACCEPT);

        try (var controller = new FakeController().answers(200, "[" + json(stored) + "]")) {
            var found = client(controller).find(PR, H1);

            assertThat(found.unwrap()).isEqualTo(Option.some(stored));
            assertThat(controller.only().method()).isEqualTo("GET");
            assertThat(controller.only().target()).isEqualTo("/api/v1/accepts?pr=7&sha=" + H1);
            assertThat(controller.only().key()).isEqualTo(KEY);
        }
    }

    @Test
    void find_noRow_isAnAbsentRow_notAnError() {
        try (var controller = new FakeController().answers(200, "[]")) {
            assertThat(client(controller).find(PR, H1).unwrap()).isEqualTo(Option.<Accept> none());
        }
    }

    @Test
    void find_aRowAtAnotherShaThanAsked_isProtocol_neverTrusted() {
        try (var controller = new FakeController().answers(200, "[" + json(row(PR, H2, AcceptVerdict.ACCEPT)) + "]")) {
            assertThat(error(client(controller).find(PR, H1))).isInstanceOf(AcceptsError.Protocol.class);
        }
    }

    @Test
    void find_twoRowsForOneKey_isProtocol() {
        var one = json(row(PR, H1, AcceptVerdict.ACCEPT));

        try (var controller = new FakeController().answers(200, "[" + one + "," + one + "]")) {
            assertThat(error(client(controller).find(PR, H1))).isInstanceOf(AcceptsError.Protocol.class);
        }
    }

    @Test
    void find_unauthorised_isAuth_31() {
        for (var status : new int[] {401, 403}) {
            try (var controller = new FakeController().answers(status, "{}")) {
                var failure = error(client(controller).find(PR, H1));

                assertThat(failure).isInstanceOf(AcceptsError.Auth.class);
                assertThat(failure.exitCode()).isEqualTo(31);
            }
        }
    }

    @Test
    void find_serverError_isUnreachable_21() {
        try (var controller = new FakeController().answers(503, "down")) {
            var failure = error(client(controller).find(PR, H1));

            assertThat(failure).isInstanceOf(AcceptsError.Unreachable.class);
            assertThat(failure.exitCode()).isEqualTo(21);
        }
    }

    @Test
    void find_nothingListening_isUnreachable() {
        int port;

        try (var controller = new FakeController()) {
            port = controller.port();
        }
        var gone = AcceptsHttp.acceptsHttp("http://127.0.0.1:" + port, KEY, Duration.ofSeconds(2));

        assertThat(error(gone.find(PR, H1))).isInstanceOf(AcceptsError.Unreachable.class);
    }

    @Test
    void find_junkOnA200_isProtocol_32() {
        try (var controller = new FakeController().answers(200, "<html>nope</html>")) {
            var failure = error(client(controller).find(PR, H1));

            assertThat(failure).isInstanceOf(AcceptsError.Protocol.class);
            assertThat(failure.exitCode()).isEqualTo(32);
        }
    }

    @Test
    void post_sendsTheRowAndTheKey_andReadsEveryOutcome() {
        var stored = row(PR, H1, AcceptVerdict.ACCEPT);
        var post = AcceptPost.acceptPost(PR, H1, AcceptVerdict.ACCEPT, "reviewer", "reports/r.md").unwrap();

        for (var outcome : AcceptAnswer.Outcome.values()) {
            var status = switch (outcome) {
                case WRITTEN -> 201;
                case EXISTS -> 200;
                case CONFLICT -> 409;
            };

            try (var controller = new FakeController().answers(status, json(AcceptAnswer.acceptAnswer(outcome, stored)))) {
                var answered = client(controller).post(post).unwrap();

                assertThat(answered.outcome()).isEqualTo(outcome);
                assertThat(answered.accept()).isEqualTo(stored);
                assertThat(controller.only().method()).isEqualTo("POST");
                assertThat(controller.only().target()).isEqualTo("/api/v1/accepts");
                assertThat(controller.only().key()).isEqualTo(KEY);
                assertThat(controller.only().body()).isEqualTo(json(post));
            }
        }
    }

    @Test
    void post_unauthorised_isAuth_serverError_isUnreachable() {
        var post = AcceptPost.acceptPost(PR, H1, AcceptVerdict.ACCEPT, "reviewer", "reports/r.md").unwrap();

        try (var controller = new FakeController().answers(403, "{}")) {
            assertThat(error(client(controller).post(post))).isInstanceOf(AcceptsError.Auth.class);
        }
        try (var controller = new FakeController().answers(500, "x")) {
            assertThat(error(client(controller).post(post))).isInstanceOf(AcceptsError.Unreachable.class);
        }
    }
}
