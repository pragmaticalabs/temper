package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.RepoCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.admin.AdminError.NoSuchRepo;
import org.pragmatica.temper.v2.temperd.rows.RepoRows;


/// `POST /api/v1/admin/repos/add?name=<owner>/<name>&url=<https address>` and `.../remove?name=<owner>/<name>`: the repositories a build may
/// name. A builder fetches each listed one it has no copy of; a builder that has a copy keeps it, with the address it was fetched
/// from, until the builder is replaced. So a removal, or a new address for a listed name, reaches only builders without a copy.
sealed interface RepoAct {
    record Parsed(AdminAct act, Repo repo) {
        static Parsed parsed(AdminAct act, Repo repo) {
            return new Parsed(act, repo);
        }
    }

    static Promise<Acted> add(SqlConnector connector, RepoCommand command) {
        return Repo.parsed(command.name(),
                           command.url())
                   .mapError(failure -> BadRequest.badRequest("repository",
                                                              failure.message()))
                   .flatMap(repo -> parsed("repo-add",
                                           repo.name() + " " + repo.url(),
                                           repo,
                                           command))
                   .async()
                   .flatMap(parsed -> connector.transactional(transaction -> added(transaction, parsed)));
    }

    static Promise<Acted> remove(SqlConnector connector, RepoCommand command) {
        return parsed("repo-remove",
                      command.name(),
                      Repo.repo(command.name(),
                                ""),
                      command).async()
                     .flatMap(parsed -> connector.transactional(transaction -> removed(transaction, parsed)));
    }

    private static Result<Parsed> parsed(String verb, String target, Repo repo, RepoCommand command) {
        return AdminLog.act(verb,
                            target,
                            command.key(),
                            command.cause())
                       .map(act -> Parsed.parsed(act, repo));
    }

    private static Promise<Acted> added(SqlConnector transaction, Parsed parsed) {
        return RepoRows.put(transaction,
                            parsed.repo())
                       .flatMap(_ -> RepoRows.list(transaction))
                       .flatMap(listed -> bounded(listed).async())
                       .flatMap(_ -> logged(transaction, parsed, "listed"));
    }

    /// A poll reports at most this many copies, so a longer list would hide some of them. Refusing here undoes the insert.
    private static Result<List<Repo>> bounded(List<Repo> listed) {
        return listed.size() > PollBody.MAX_MIRRORS
               ? BadRequest.badRequest("repository", PollBody.MAX_MIRRORS + " are listed already").result()
               : Result.success(listed);
    }

    private static Promise<Acted> removed(SqlConnector transaction, Parsed parsed) {
        return RepoRows.remove(transaction,
                               parsed.repo().name())
                       .flatMap(rows -> found(rows,
                                              parsed.repo()).async())
                       .flatMap(_ -> logged(transaction, parsed, "removed"));
    }

    private static Result<Integer> found(int rows, Repo repo) {
        return rows == 0
               ? NoSuchRepo.noSuchRepo(repo.name()).result()
               : Result.success(rows);
    }

    private static Promise<Acted> logged(SqlConnector transaction, Parsed parsed, String outcome) {
        return AdminLog.now()
                       .flatMap(at -> AdminLog.record(transaction,
                                                      parsed.act(),
                                                      at))
                       .map(stamped -> Acted.acted(stamped, outcome));
    }

    record unused() implements RepoAct {}
}
