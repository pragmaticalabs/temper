package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Result.success;


/// The records of the host's user and group databases (`getent`), asked for through the command seam and read by the one parser
/// against the entry's `Grammar` (C-S2-PARSE-5). The answer is three-way, as `HostFiles.find` is: one record read (`some`), proof that
/// the database has no such record (`none`: `getent` exits 2), or a failure `Unreadable` for every other way the question ends
/// (any other exit status, a command that could not be run, a text that is not exactly one record). A missing record is never an
/// empty one.
public sealed interface HostRecords {
    /// `getent`'s exit status for a key the database has no record of.
    int NO_RECORD = 2;

    /// A database `getent` reads, with the grammar of its one record.
    enum Database {
        GROUP("group", Grammar.GROUP_ROW),
        PASSWD("passwd", Grammar.PASSWD_ROW);
        private final String name;
        private final Grammar grammar;
        Database(String name, Grammar grammar) {
            this.name = name;
            this.grammar = grammar;
        }
        /// The argument vector that asks for the record of `key`.
        public List<String> argv(String key) {
            return List.of("getent", name, key);
        }
        /// The grammar of the database's record.
        public Grammar grammar() {
            return grammar;
        }
    }

    /// The record of `key`, or none when the database has none.
    static Result<Option<HostTable>> find(CommandRunner runner, Database database, String key) {
        return runner.run(database.argv(key))
                     .mapError(cause -> Unreadable.unreadable(what(database, key),
                                                              cause.message()))
                     .flatMap(output -> answered(database, key, output));
    }

    /// The names of the groups of `user`, the primary one among them (`id -Gn`). Unlike `find`, there is no absence: a user the host
    /// does not know, any other exit status, a command that could not be run and a text that is not one line of names are each a failure
    /// `Unreadable`, so a group set that was not read never reads as a short one.
    static Result<List<String>> groupsOf(CommandRunner runner, String user) {
        return runner.run(List.of("id", "-Gn", user))
                     .mapError(cause -> Unreadable.unreadable(groupsWhat(user),
                                                              cause.message()))
                     .flatMap(output -> groupsAnswered(user, output));
    }

    private static Result<List<String>> groupsAnswered(String user, CommandOutput output) {
        return output.exit() == 0
               ? HostText.table(Grammar.GROUP_NAMES,
                                output.output())
                         .flatMap(HostTable::list)
               : Unreadable.unreadable(groupsWhat(user),
                                       "exit " + output.exit())
                           .result();
    }

    private static String groupsWhat(String user) {
        return "id -Gn " + user;
    }

    private static Result<Option<HostTable>> answered(Database database, String key, CommandOutput output) {
        return switch (output.exit()) {
            case 0 -> HostText.table(database.grammar(), output.output()).map(Option::some);
            case NO_RECORD -> success(Option.<HostTable> none());
            default -> Unreadable.unreadable(what(database, key), "exit " + output.exit()).result();
        };
    }

    private static String what(Database database, String key) {
        return "getent " + database.name + " " + key;
    }

    record unused() implements HostRecords {}
}
