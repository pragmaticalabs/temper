package org.pragmatica.temper.v2.agent;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.PrepareState;
import org.pragmatica.temper.v2.agent.unit.Preparations;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;

/// The production source step (`JobSources`, handed in) seen from a test: every call is delegated, and `ended` counts down when the first prepare it began has ENDED
/// (its state has left `Pending`: made or failed), so a test waits on the end of the prepare itself and not on a sleep after a side effect of it.
final class EndedPreparations implements Preparations {
    private static final long PARK_NANOS = Duration.ofMillis(2).toNanos();
    final CountDownLatch ended = new CountDownLatch(1);
    private final Preparations delegate;
    private final Duration bound;
    private final AtomicBoolean watching = new AtomicBoolean();

    EndedPreparations(Preparations delegate, Duration bound) {
        this.delegate = delegate;
        this.bound = bound;
    }

    @Override
    public Result<Unit> begin(TicketId id, Spec spec, Option<String> bundleSha256) {
        var begun = delegate.begin(id, spec, bundleSha256);

        if (begun.isSuccess() && watching.compareAndSet(false, true)) {
            Thread.ofVirtual().start(() -> awaitEnd(id));
        }
        return begun;
    }

    /// Reads the state until it has left `Pending`, at most `bound`; past the bound the latch stays up and the waiting test fails on its own timeout.
    private void awaitEnd(TicketId id) {
        var until = System.nanoTime() + bound.toNanos();

        while (delegate.state(id) instanceof PrepareState.Pending && System.nanoTime() < until) {
            LockSupport.parkNanos(PARK_NANOS);
        }
        if (!(delegate.state(id) instanceof PrepareState.Pending)) {
            ended.countDown();
        }
    }

    @Override
    public PrepareState state(TicketId id) {
        return delegate.state(id);
    }

    @Override
    public Unit rejected(TicketId id, Cause cause) {
        return delegate.rejected(id, cause);
    }

    @Override
    public Unit forget(TicketId id) {
        return delegate.forget(id);
    }
}
