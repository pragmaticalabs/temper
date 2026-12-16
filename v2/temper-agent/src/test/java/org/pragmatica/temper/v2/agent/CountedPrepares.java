package org.pragmatica.temper.v2.agent;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/// The single prepare thread of `JobSources` seen from a test: `begun` counts the tasks handed to it (on the submitting thread, so before `submit` returns), and `ended`
/// counts down when the first task has left the thread, after its last git call, whether it was cancelled or not.
final class CountedPrepares extends ThreadPoolExecutor {
    final AtomicInteger begun = new AtomicInteger();
    final CountDownLatch ended = new CountDownLatch(1);

    CountedPrepares() {
        super(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> Thread.ofPlatform().daemon().name("counted-prepare").unstarted(task));
    }

    @Override
    public void execute(Runnable task) {
        begun.incrementAndGet();
        super.execute(task);
    }

    @Override
    protected void afterExecute(Runnable task, Throwable thrown) {
        ended.countDown();
    }
}
