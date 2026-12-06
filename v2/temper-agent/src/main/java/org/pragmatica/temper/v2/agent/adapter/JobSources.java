package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.source.SourceFetch;
import org.pragmatica.temper.v2.agent.source.SourcePreparation;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The production source step of an accepted offer (TK3): the workspace `<workspaces>/<id>` is made from the bundle the offer names (`SourceWorkspace`:
/// fetched, size, hash, head, verify, worktree, read back) in the mirror of the offer's repo (`<mirrors>/<repo>.git`, provisioned by the host: MARKED GUESS,
/// a mirror that is not there fails the preparation as `NotMade`). An id the book already holds was prepared when its `accept.json` was written (the write follows the
/// preparation), so nothing is made again. An id the book does not hold has no workspace worth keeping: a leftover of an earlier preparation is cleared first
/// (`SourceWorkspace.discarded`), so a stop between the preparation and the accept never makes the retry fail.
public sealed interface JobSources {
    static SourcePreparation jobSources(TicketStore tickets,
                                        SourceFetch fetch,
                                        CommandRunner git,
                                        Path mirrors,
                                        Path workspaces) {
        return offer -> tickets.accept(offer.id())
                               .flatMap(held -> held.isPresent()
                                                ? success(unit())
                                                : made(offer,
                                                       SourceWorkspace.sourceWorkspace(fetch,
                                                                                       git,
                                                                                       mirrors.resolve(offer.spec()
                                                                                                            .repo()
                                                                                                      + ".git")),
                                                       workspaces));
    }

    private static Result<Unit> made(Offer offer, SourceWorkspace workspace, Path workspaces) {
        var path = workspaces.resolve(offer.id().value());

        return workspace.discarded(path)
                        .flatMap(_ -> workspace.prepare(offer.source(),
                                                        offer.spec().sha(),
                                                        path))
                        .map(_ -> unit());
    }

    record unused() implements JobSources {}
}
