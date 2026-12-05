package org.pragmatica.temper.v2.temperd.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;


/// The burst of the race tests: every call waits at one gate, the gate opens once every call is queued on its own thread, and the
/// results come back in the order of the calls.
interface Together {
    static <T> List<T> together(List<Callable<T>> calls) throws Exception {
        var gate = new CountDownLatch(1);

        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            var futures = calls.stream().map(call -> pool.submit(() -> afterGate(gate, call))).toList();
            var results = new ArrayList<T>();

            gate.countDown();
            for (var future : futures) {
                results.add(future.get(90, TimeUnit.SECONDS));
            }

            return results;
        }
    }

    private static <T> T afterGate(CountDownLatch gate, Callable<T> call) throws Exception {
        gate.await();

        return call.call();
    }
}
