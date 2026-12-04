package org.pragmatica.temper.v2.arch;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// The control of `NoUnwiredSeamsArchTest`: a seam implementation whose one method says yes and does nothing. The detector must flag
/// it, or the rule over the real classes proves nothing.
final class NoOpSeamFixture implements AnswerExtras {
    @Override
    public Result<Unit> apply(AnswerBody answer) {
        return success(unit());
    }
}
