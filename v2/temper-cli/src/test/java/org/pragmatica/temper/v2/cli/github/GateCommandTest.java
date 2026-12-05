package org.pragmatica.temper.v2.cli.github;

import java.nio.file.Path;

import org.pragmatica.temper.v2.cli.gate.AcceptsError;
import org.pragmatica.temper.v2.cli.gate.GateCommand;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.temper.v2.cli.github.GhWorld.*;
import static org.pragmatica.temper.v2.cli.github.Gates.PR;
import static org.pragmatica.temper.v2.cli.github.Gates.row;
import static org.assertj.core.api.Assertions.assertThat;


/// `temper gate` end to end over the PATH gh fake: GO is 0, a NO is 40 with its reasons, a read that fails is never either, and the gate writes nothing.
class GateCommandTest {
    @TempDir
    Path tmp;

    private GhWorld green() {
        return create(tmp).runs(H1,
                                "build completed success " + T0 + " " + T0,
                                "test completed success " + T0 + " " + T0);
    }

    @Test
    void accepted_green_headIsTheSha_isGo_0_andNothingIsWritten() {
        var world = green();
        var answer = GateCommand.run(PR,
                                     H1,
                                     BASE,
                                     world.github(),
                                     FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT)));

        assertThat(answer.code()).isEqualTo(0);
        assertThat(answer.out()).startsWith("GO");
        assertThat(world.state().getProperty("draft")).isEqualTo("true");
        assertThat(world.state().getProperty("queued_oid", "")).isEmpty();
    }

    @Test
    void noAcceptAtTheSha_isNo_40_namingTheReason() {
        var answer = GateCommand.run(PR, H1, BASE, green().github(), FixedAccepts.empty());

        assertThat(answer.code()).isEqualTo(40);
        assertThat(answer.out() + answer.err()).contains("no-accept-at-sha");
    }

    @Test
    void anEmptyRuleset_isNo_40_neverGo() {
        var world = green().set("rules." + BASE, "");
        var answer = GateCommand.run(PR,
                                     H1,
                                     BASE,
                                     world.github(),
                                     FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT)));

        assertThat(answer.code()).isEqualTo(40);
        assertThat(answer.out() + answer.err()).contains("no-required-checks");
    }

    @Test
    void aGhThatFails_is21_neverGoNorNo() {
        var world = green().set("mode", "fail");
        var answer = GateCommand.run(PR,
                                     H1,
                                     BASE,
                                     world.github(),
                                     FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT)));

        assertThat(answer.code()).isEqualTo(21);
    }

    @Test
    void aControllerThatFails_carriesItsOwnExitCode() {
        var github = green().github();
        var unreachable = GateCommand.run(PR,
                                          H1,
                                          BASE,
                                          github,
                                          FixedAccepts.finding(AcceptsError.Unreachable.unreachable("down")));
        var auth = GateCommand.run(PR,
                                   H1,
                                   BASE,
                                   github,
                                   FixedAccepts.finding(AcceptsError.Auth.auth("403")));
        var protocol = GateCommand.run(PR,
                                       H1,
                                       BASE,
                                       github,
                                       FixedAccepts.finding(AcceptsError.Protocol.protocol("junk")));

        assertThat(unreachable.code()).isEqualTo(21);
        assertThat(auth.code()).isEqualTo(31);
        assertThat(protocol.code()).isEqualTo(32);
    }

    @Test
    void checksReadAtTheGatedSha_notTheHead() {
        var world = create(tmp).runs(H2,
                                     "build completed success " + T0 + " " + T0,
                                     "test completed success " + T0 + " " + T0)
                          .runs(H1,
                                "build completed failure " + T0 + " " + T0,
                                "test completed success " + T0 + " " + T0);
        var answer = GateCommand.run(PR,
                                     H1,
                                     BASE,
                                     world.github(),
                                     FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT)));

        assertThat(answer.code()).isEqualTo(40);
        assertThat(answer.out() + answer.err()).contains("checks-red");
    }

    @Test
    void checksReadAtTheGatedSha_evenWhenTheHeadHasMovedOn() {
        var world = create(tmp).set("head", H2)
                          .runs(H2,
                                "build completed success " + T0 + " " + T0,
                                "test completed success " + T0 + " " + T0)
                          .runs(H1,
                                "build completed failure " + T0 + " " + T0,
                                "test completed success " + T0 + " " + T0);
        var answer = GateCommand.run(PR,
                                     H1,
                                     BASE,
                                     world.github(),
                                     FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT)));

        assertThat(answer.code()).isEqualTo(40);
        assertThat(answer.out() + answer.err()).contains("checks-red");
    }
}
