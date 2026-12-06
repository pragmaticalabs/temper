package org.pragmatica.temper.v2.arch;

import java.util.concurrent.ExecutorService;

/// Inputs of `PollStepReachTest`: a poll step that makes the upload call itself (the failure input), one that hands it to a worker, and one that hands a call off while a synchronous one stays.
final class PollStepFixtures {
    private PollStepFixtures() {}

    interface UploadTransport {
        void put(String record);
    }

    static final class CallsTheTransportItself {
        private final UploadTransport transport;

        CallsTheTransportItself(UploadTransport transport) {
            this.transport = transport;
        }

        void pollOnce() {
            transport.put("record");
        }
    }

    static final class HandsTheTransportToAWorker {
        private final UploadTransport transport;
        private final ExecutorService worker;

        HandsTheTransportToAWorker(UploadTransport transport, ExecutorService worker) {
            this.transport = transport;
            this.worker = worker;
        }

        void pollOnce() {
            worker.submit(() -> transport.put("record"));
        }
    }

    static final class HandsFromInsideALambda {
        private final UploadTransport transport;
        private final ExecutorService worker;
        private final java.util.Map<String, java.util.concurrent.Future<?>> flying = new java.util.concurrent.ConcurrentHashMap<>();

        HandsFromInsideALambda(UploadTransport transport, ExecutorService worker) {
            this.transport = transport;
            this.worker = worker;
        }

        void pollOnce() {
            flying.computeIfAbsent("id", key -> worker.submit(() -> transport.put(key)));
        }
    }

    static final class HandsOneAndCallsOneItself {
        private final UploadTransport transport;
        private final ExecutorService worker;

        HandsOneAndCallsOneItself(UploadTransport transport, ExecutorService worker) {
            this.transport = transport;
            this.worker = worker;
        }

        void pollOnce() {
            worker.submit(() -> transport.put("handed"));
            transport.put("direct");
        }
    }
}
