package org.pragmatica.temper.v2.temperd.rows;

import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;


/// The `repos` table (V019): the repositories a build may name. A name is one repository however it is spelled; the last spelling
/// an operator gave is the one listed.
public sealed interface RepoRows {
    String LIST = "SELECT name, url FROM repos ORDER BY lower(name)";

    String PUT = "INSERT INTO repos(name, url) VALUES (?, ?)"
               + " ON CONFLICT (lower(name)) DO UPDATE SET name = excluded.name, url = excluded.url";

    String REMOVE = "DELETE FROM repos WHERE lower(name) = lower(?)";

    static Promise<List<Repo>> list(SqlConnector connector) {
        return connector.queryList(LIST,
                                   row -> Result.all(row.getString("name"),
                                                     row.getString("url"))
                                                .map(Repo::repo));
    }

    static Promise<Integer> put(SqlConnector transaction, Repo repo) {
        return transaction.update(PUT, repo.name(), repo.url());
    }

    /// How many rows left: 0 when the repository is not listed.
    static Promise<Integer> remove(SqlConnector transaction, String name) {
        return transaction.update(REMOVE, name);
    }

    record unused() implements RepoRows {}
}
