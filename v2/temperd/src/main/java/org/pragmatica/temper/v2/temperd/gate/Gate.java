package org.pragmatica.temper.v2.temperd.gate;

import java.time.OffsetDateTime;
import java.util.List;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer.Outcome;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.gate.GateError.BadRequest;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.RowsError.CorruptRow;


/// The Gate slice (design 9, 11.1): `POST /api/v1/accepts` writes a reviewer's verdict on one commit once, `GET /api/v1/accepts?pr=&sha=`
/// reads it. The key `(pr, sha)` is unique in Postgres (V006), and the insert is `ON CONFLICT (pr, sha) DO NOTHING`: of two posts at one
/// key exactly one writes, whatever the order, and a post that finds the key taken waits for the taker's transaction to end. The answer is
/// always the stored row (read after the insert): `written` when this post made it, `exists` when the stored verdict is the posted one,
/// `conflict` when it is not (the first verdict at a head is final, G2). Served routes: [GateRoutes].
@Slice
public interface Gate {
    /// A post as it arrived: the raw JSON body (the slice parses it, so a bad body is the slice's `400`).
    record PostCommand(String body) {
        public static PostCommand postCommand(String body) {
            return new PostCommand(body);
        }
    }

    /// A lookup as it arrived: the two query parts, raw.
    record Lookup(String pr, String sha) {
        public static Lookup lookup(String pr, String sha) {
            return new Lookup(pr, sha);
        }
    }

    /// The checked key of a lookup.
    record Key(long pr, String sha) {
        static Key key(long pr, String sha) {
            return new Key(pr, sha);
        }
    }

    Promise<AcceptAnswer> post(PostCommand command);
    /// The row at the key: none or one.
    Promise<List<Accept>> find(Lookup lookup);

    record gate(SqlConnector connector) implements Gate {
        static final String INSERT = "INSERT INTO accepts(pr, sha, verdict, reviewer, report, accepted_at) VALUES (?, ?, ?, ?, ?, ?)"
                                   + " ON CONFLICT (pr, sha) DO NOTHING";

        static final String SELECT = "SELECT pr, sha, verdict, reviewer, report, accepted_at FROM accepts WHERE pr = ? AND sha = ?";

        @Override
        public Promise<AcceptAnswer> post(PostCommand command) {
            return ProtocolJson.mapper()
                               .readString(command.body(),
                                           AcceptPost.class)
                               .mapError(failure -> BadRequest.badRequest("accept",
                                                                          failure.message()))
                               .async()
                               .flatMap(this::written);
        }

        @Override
        public Promise<List<Accept>> find(Lookup lookup) {
            return Result.all(Accept.pr(parse(lookup.pr())),
                              Accept.sha(lookup.sha()))
                         .map(Key::key)
                         .mapError(failure -> BadRequest.badRequest("key",
                                                                    failure.message()))
                         .async()
                         .flatMap(key -> stored(key.pr(),
                                                key.sha()));
        }

        private Promise<AcceptAnswer> written(AcceptPost post) {
            return ControllerClock.read()
                                  .map(ReadClock::now)
                                  .async()
                                  .flatMap(at -> connector.update(INSERT,
                                                                  post.pr(),
                                                                  post.sha(),
                                                                  post.verdict().text(),
                                                                  post.by(),
                                                                  post.report(),
                                                                  at.value()))
                                  .flatMap(count -> stored(post.pr(),
                                                           post.sha()).flatMap(rows -> answered(post, count, rows)));
        }

        private Promise<List<Accept>> stored(Long pr, String sha) {
            return connector.queryList(SELECT, gate::row, pr, sha);
        }

        private Promise<AcceptAnswer> answered(AcceptPost post, int count, List<Accept> rows) {
            return rows.stream()
                       .findFirst()
                       .map(row -> AcceptAnswer.acceptAnswer(outcome(post.verdict(),
                                                                     count,
                                                                     row),
                                                             row))
                       .map(Promise::success)
                       .orElseGet(() -> CorruptRow.corruptRow("accepts",
                                                              post.pr() + "/" + post.sha(),
                                                              "no row at the key after the insert")
                                                  .promise());
        }

        private static Outcome outcome(AcceptVerdict posted, int count, Accept row) {
            return count == 1
                   ? Outcome.WRITTEN
                   : row.verdict() == posted
                     ? Outcome.EXISTS
                     : Outcome.CONFLICT;
        }

        private static long parse(String raw) {
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException notANumber) {
                return 0;
            }
        }

        static Result<Accept> row(RowAccessor row) {
            return Result.all(row.getLong("pr"),
                              row.getString("sha"),
                              row.getString("verdict").flatMap(AcceptVerdict::acceptVerdict),
                              row.getString("reviewer"),
                              row.getString("report"),
                              row.getObject("accepted_at", OffsetDateTime.class)
                                 .flatMap(at -> UtcInstant.utcInstant(at.toInstant())))
                         .flatMap(Accept::accept);
        }
    }

    static Gate gate(@Sql SqlConnector connector) {
        return new gate(connector);
    }
}
