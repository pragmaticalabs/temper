package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.GrantBudget;
import org.pragmatica.temper.v2.agent.book.GrantRecord;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Result.success;


/// The job book's JSON boundary: `accept.json` and `grant.json` read from the text a `TicketFiles` returns, and `accept.json`
/// written as text. A text that is not a record is a failure, never an absent file.
public sealed interface BookStores {
    JsonMapper MAPPER = ProtocolJson.mapper(BaselineMixins.ALL);
    /// `grant.json` is read with every creator property required: a baseline primitive that is missing is a failure, never a zero.
    JsonMapper GRANT_MAPPER = ProtocolJson.requiredMapper(BaselineMixins.ALL);

    static TicketStore jsonStore(TicketFiles files) {
        return new JsonTickets(files);
    }

    /// The text of `accept.json` (WP5 writes the file).
    static Result<String> acceptText(AcceptRecord record) {
        return MAPPER.writeAsString(record);
    }

    /// The reading `acceptText` inverts.
    static Result<AcceptRecord> acceptRecord(String text) {
        return MAPPER.readString(text, AcceptRecord.class);
    }

    /// The text of `grant.json` (the grant writer's).
    static Result<String> grantText(GrantRecord record) {
        return MAPPER.writeAsString(record);
    }

    /// The reading `grantText` inverts.
    static Result<GrantRecord> grantRecord(String text) {
        return GRANT_MAPPER.readString(text, GrantRecord.class).fold(parse -> TicketStore.GrantUnparseable.grantUnparseable(parse).<GrantRecord> result(),
                                                                     Result::success);
    }

    /// The budget of a `grant.json`; the other fields are ignored.
    static Result<GrantBudget> grantBudget(String text) {
        return GRANT_MAPPER.readString(text, GrantBudget.class);
    }

    record JsonTickets(TicketFiles files) implements BookStores, TicketStore {
        public JsonTickets(TicketFiles files) {
            this.files = files;
            Components.nonNull(this);
        }

        @Override
        public Result<List<TicketId>> tickets() {
            return files.tickets();
        }

        @Override
        public boolean settled(TicketId id) {
            return files.settled(id);
        }

        @Override
        public Result<Boolean> sealed(TicketId id) {
            return files.find(id, BookPaths.DURABLE)
                        .map(Option::isPresent);
        }

        @Override
        public Result<Boolean> cancelRequested(TicketId id) {
            return files.find(id, BookPaths.CANCEL)
                        .map(Option::isPresent);
        }

        @Override
        public Result<Boolean> started(TicketId id) {
            return files.find(id, BookPaths.UNIT)
                        .map(Option::isPresent);
        }

        @Override
        public Result<Boolean> recorded(TicketId id) {
            return files.find(id, BookPaths.SEALED)
                        .map(Option::isPresent);
        }

        @Override
        public Result<Option<AcceptRecord>> accept(TicketId id) {
            return files.find(id, BookPaths.ACCEPT)
                        .flatMap(BookStores::acceptOf);
        }

        @Override
        public Result<Option<UtcInstant>> grantedAt(TicketId id) {
            return files.find(id, BookPaths.GRANT)
                        .flatMap(BookStores::grantedAtOf);
        }

        @Override
        public Result<Option<GrantBudget>> grant(TicketId id) {
            return files.find(id, BookPaths.GRANT)
                        .flatMap(BookStores::grantOf);
        }
    }

    private static Result<Option<AcceptRecord>> acceptOf(Option<String> text) {
        return text.map(BookStores::someAccept)
                   .or(success(none()));
    }

    private static Result<Option<AcceptRecord>> someAccept(String body) {
        return acceptRecord(body).map(Option::some);
    }

    private static Result<Option<UtcInstant>> grantedAtOf(Option<String> text) {
        return text.map(body -> grantRecord(body).map(grant -> Option.some(grant.baseline().at())))
                   .or(success(none()));
    }

    private static Result<Option<GrantBudget>> grantOf(Option<String> text) {
        return text.map(BookStores::someGrant)
                   .or(success(none()));
    }

    private static Result<Option<GrantBudget>> someGrant(String body) {
        return grantBudget(body).map(Option::some);
    }

    record unused() implements BookStores {}
}
