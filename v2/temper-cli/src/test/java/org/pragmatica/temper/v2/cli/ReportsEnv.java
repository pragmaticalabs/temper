package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.DiskReportFiles;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;


/// A controller that serves one ticket body and one reports document, and records what it was asked.
final class ReportsEnv {
    private ReportsEnv() {}

    /// A sealed ticket's body; `cuts` is the text added to its archive pointer.
    static String ticket(String cuts) {
        return "{\"id\":\"t10000000000\",\"state\":\"SEALED\",\"record\":{\"other\":1,\"archive\":{\"sha256\":\""
             + "a".repeat(64)
             + "\",\"size\":10" + cuts
             + "}}}";
    }

    static Env env(String ticket, String document, List<String> asked) {
        return Env.env(new Serving(ticket, document, asked),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("reports read the body as served");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               return Result.success(List.of());
                           }
                       },
                       () -> Instant.parse("2026-12-26T10:00:00Z"),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       (_, _) -> {
                           throw new AssertionError("reports bundle nothing");
                       },
                       ProtocolSubmitCodec.PROTOCOL)
                  .withFiles(DiskReportFiles.DISK);
    }

    private record Serving(String ticket, String document, List<String> asked) implements Wire {
        @Override
        public Result<String> show(String ticketId) {
            asked.add("show " + ticketId);

            return Result.success(ticket);
        }

        @Override
        public Result<String> reports(String ticketId) {
            asked.add("reports " + ticketId);

            return Result.success(document);
        }

        @Override
        public Result<String> log(String ticketId) {
            throw unasked();
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            throw unasked();
        }

        @Override
        public Result<String> lane(String lane) {
            throw unasked();
        }

        @Override
        public Result<String> hosts() {
            throw unasked();
        }

        @Override
        public Result<String> alarmsServed() {
            throw unasked();
        }

        @Override
        public Result<String> cancel(String ticketId, String lane) {
            throw unasked();
        }

        @Override
        public Result<String> booking(String mode, String cause) {
            throw unasked();
        }

        @Override
        public Result<String> overbook(String host, String percent, Option<String> jobs, String cause) {
            throw unasked();
        }

        @Override
        public Result<String> smallSlot(String host, String set, String cause) {
            throw unasked();
        }

        @Override
        public Result<String> memoryLimit(String host, String gib, String cause) {
            return smallSlot(host, gib, cause);
        }

        @Override
        public Result<String> repos() {
            return hosts();
        }

        @Override
        public Result<String> addRepo(String name, String url, String cause) {
            return smallSlot(name, url, cause);
        }

        @Override
        public Result<String> removeRepo(String name, String cause) {
            return smallSlot(name, "", cause);
        }

        @Override
        public Result<String> upload(byte[] bundle) {
            throw unasked();
        }

        @Override
        public Result<String> submit(String body) {
            throw unasked();
        }

        private static AssertionError unasked() {
            return new AssertionError("only the ticket and its reports are read");
        }
    }
}
