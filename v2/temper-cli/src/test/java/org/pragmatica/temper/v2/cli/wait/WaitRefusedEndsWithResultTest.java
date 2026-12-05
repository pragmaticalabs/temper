package org.pragmatica.temper.v2.cli.wait;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.ResultFile;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// F3 (report v214): the result file is the contract of EVERY exit of `temper wait`, 30 (a missing route) and 31 (a refused key)
/// included. A read that cannot heal ends the wait at once, and the end yields a `WaitResult` carrying that code, written like any
/// other. Outcomes are compared by their wire text so the pin reads the contract, not a type.
class WaitRefusedEndsWithResultTest {
    @TempDir
    Path dir;

    @Test
    void refusedKey_endsWithAResultOfCode31_afterOneRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> ReadFailure.Auth.auth(401, "401").result());
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

        assertThat(result.code()).isEqualTo(31);
        assertThat(result.outcome().text()).isEqualTo("auth");
        assertThat(result.subjects().get(0).outcome().text()).isEqualTo("auth");
        assertThat(reads.readsOf("t")).containsExactly("t@0");
        assertThat(time.elapsed().toSeconds()).isZero();
    }

    @Test
    void missingRoute_endsWithAResultOfCode30_afterOneRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> ReadFailure.Missing.missing("/api/v1/tickets/t", "no such route").result());
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

        assertThat(result.code()).isEqualTo(30);
        assertThat(result.outcome().text()).isEqualTo("usage");
        assertThat(result.subjects().get(0).outcome().text()).isEqualTo("usage");
        assertThat(reads.readsOf("t")).containsExactly("t@0");
    }

    @Test
    void refusal_keepsTheSubjectsAlreadyRead_andLeavesTheRestUnread() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("ok", at -> served(Verdict.Passed.passed()))
                                           .ticket("t", at -> ReadFailure.Auth.auth(403, "403").result())
                                           .ticket("later", at -> served(Verdict.Passed.passed()));
        var result = run(spec(MINUTE.multipliedBy(10), "ok", "t", "later"), time, reads);

        assertThat(result.code()).isEqualTo(31);
        assertThat(result.subjects().get(0).outcome().text()).isEqualTo("ok");
        assertThat(result.subjects().get(1).outcome().text()).isEqualTo("auth");
        assertThat(result.subjects().get(2).outcome().text()).isEqualTo("deadline");
        assertThat(reads.readsOf("later")).isEmpty();
    }

    @Test
    void refusal_isWrittenToTheResultFile_andReadsBackTheSame() throws Exception {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> ReadFailure.Auth.auth(401, "401").result());
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);
        var target = dir.resolve("result.json");

        assertThat(ResultFile.write(target, result).isSuccess()).isTrue();
        var read = ProtocolJson.mapper().readString(Files.readString(target), WaitResult.class).unwrap();

        assertThat(read).isEqualTo(result);
        assertThat(read.code()).isEqualTo(31);
    }
}
