package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


/// `temper reports <id> [--out FILE]`: the `reports.xml` of the ticket's archive as the controller serves it, to FILE (which must
/// not exist) or else to stdout. When the seal cut it, or the ticket's answer does not say whether it did, the document is still
/// written, stderr says so and the code is `INCOMPLETE` (15), so a cut document is never counted as whole. A ticket served as its
/// re-book (#538) is read as the re-book, whose counts `show` gives.
public sealed interface ReportsVerbs {
    int INCOMPLETE = ExitCodes.exitCode(WaitOutcome.INCOMPLETE);
    String USAGE = "usage: temper reports <id> [--out FILE]";

    /// The served document with what has to be said beside it: the notes for stderr, and whether it is known to be whole.
    record Served(String document, String note, boolean whole) {
        static Served served(String document, String note, boolean whole) {
            return new Served(document, note, whole);
        }

        int code() {
            return whole
                   ? 0
                   : INCOMPLETE;
        }
    }

    static Cli.Answer reports(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of("--out"),
                           Set.of())
                    .flatMap(flags -> named(flags, env))
                    .fold(Cli::failed, answer -> answer);
    }

    private static Result<Cli.Answer> named(Flags flags, Env env) {
        return flags.positional()
                    .size() == 1
               ? read(flags.positional().getFirst(),
                      env).flatMap(served -> delivered(served, flags.value("--out"), env.files()))
               : Refusal.usage(USAGE).result();
    }

    /// The reports of ticket `id`, or of the re-book served in its place.
    static Result<Served> read(String id, Env env) {
        return Refusal.safeTicketId(id)
                      .flatMap(env.wire()::show)
                      .flatMap(env.codec()::archive)
                      .flatMap(ticket -> env.wire()
                                            .reports(ticket.id())
                                            .map(document -> beside(ticket, document)));
    }

    private static Served beside(ServedArchive ticket, String document) {
        var rebooked = ticket.original()
                             .map(original -> original
                                             + " was re-booked as " + ticket.id()
                                             + ": these are the reports of " + ticket.id()
                                             + "\n")
                             .or("");

        return ticket.archive()
                     .fold(() -> Served.served(document,
                                               rebooked
                                              + "cannot tell whether the seal cut " + ArchiveRef.REPORTS
                                              + ": the ticket's answer names no archive\n",
                                               false),
                           archive -> measured(rebooked,
                                               document,
                                               missing(archive)));
    }

    private static Served measured(String rebooked, String document, long missing) {
        return missing == 0
               ? Served.served(document, rebooked, true)
               : Served.served(document,
                               rebooked + ArchiveRef.REPORTS
                              + " was cut at the seal: " + missing
                              + " bytes are missing; do not count it as whole\n",
                               false);
    }

    private static long missing(ArchiveRef archive) {
        return archive.cuts()
                      .map(cuts -> cuts.stream()
                                       .filter(cut -> ArchiveRef.REPORTS.equals(cut.member()))
                                       .mapToLong(ArchiveRef.Cut::bytes)
                                       .sum())
                      .or(0L);
    }

    private static Result<Cli.Answer> delivered(Served served, Option<String> out, ReportFiles disk) {
        return out.fold(() -> Result.success(Cli.Answer.answer(served.code(), served.document(), served.note())),
                        file -> disk.writeNew(file,
                                              served.document())
                                    .map(_ -> Cli.Answer.answer(served.code(),
                                                                "",
                                                                served.note())));
    }

    record unused() implements ReportsVerbs {}
}
