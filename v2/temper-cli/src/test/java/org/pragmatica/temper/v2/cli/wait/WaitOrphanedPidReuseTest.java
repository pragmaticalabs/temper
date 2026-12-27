package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// S5 WaitOrphanedPidReuseTest (S5:51, D:1397): the wait's parent is a pid AND its start instant. The same pid with a new start
/// instant is another process that reused the number: the wait ended with 22, as it does when the parent is gone. The check is
/// before the reads of each poll.
class WaitOrphanedPidReuseTest {
    private static final Parent ORIGINAL = Parent.parent(4242, T0.minusSeconds(5));

    private static ScriptedReads running(FakeTime time) {
        return new ScriptedReads(time).ticket("a", at -> served(Verdict.Running.running("c")));
    }

    @Test
    void samePidNewStartInstant_isOrphaned() {
        var time = new FakeTime();
        var parents = new FakeParents();
        var reads = running(time);

        parents.by = at -> at.toSeconds() >= 120
                           ? Option.some(Parent.parent(4242, T0.plusSeconds(90)))
                           : Option.some(ORIGINAL);
        var result = run(spec(MINUTE.multipliedBy(30), "a"), time, parents, reads);

        assertThat(result.code()).isEqualTo(22);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.ORPHANED);
        assertThat(reads.readsOf("a")).startsWith("a@0", "a@3").endsWith("a@117");
        assertThat(time.elapsed()).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void parentGone_isOrphaned() {
        var time = new FakeTime();
        var parents = new FakeParents();

        parents.by = at -> at.toSeconds() >= 60
                           ? Option.none()
                           : Option.some(ORIGINAL);
        var result = run(spec(MINUTE.multipliedBy(30), "a"), time, parents, running(time));

        assertThat(result.code()).isEqualTo(22);
    }

    @Test
    void sameParentThroughout_isNotOrphaned() {
        var time = new FakeTime();
        var parents = new FakeParents();

        parents.by = at -> Option.some(ORIGINAL);
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, parents, running(time));

        assertThat(result.code()).isEqualTo(24);
    }

    @Test
    void noParentAtTheStart_isOrphanedAtOnce_withNoRead() {
        var time = new FakeTime();
        var parents = new FakeParents();
        var reads = running(time);

        parents.by = at -> Option.none();
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, parents, reads);

        assertThat(result.code()).isEqualTo(22);
        assertThat(reads.log).isEmpty();
    }
}
