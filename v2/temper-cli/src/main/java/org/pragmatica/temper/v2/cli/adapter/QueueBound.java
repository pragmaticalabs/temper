package org.pragmatica.temper.v2.cli.adapter;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Bounded;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import tools.jackson.databind.JsonNode;


/// The default `temper queue` (#504): every live row as served, then the newest `keep` sealed or ingested rows by `submitted_at`. Rows are
/// printed as the controller served them (the same objects, only fewer); a body that is not a JSON array is a protocol failure (32).
public sealed interface QueueBound {
    static Result<Bounded> bounded(List<String> live, List<String> sealed, int keep) {
        return rowsOf(live).flatMap(liveRows -> withSealed(liveRows, sealed, keep));
    }

    private static Result<Bounded> withSealed(List<JsonNode> live, List<String> sealed, int keep) {
        return rowsOf(sealed).map(sealedRows -> assemble(live, sealedRows, keep));
    }

    private static Bounded assemble(List<JsonNode> liveReads, List<JsonNode> sealedRead, int keep) {
        var shown = new HashSet<String>();
        var live = firstOfEachId(liveReads, shown);
        var sealed = firstOfEachId(sealedRead, shown);
        var newest = sealed.stream()
                           .sorted(Comparator.comparing(QueueBound::submittedAt).reversed())
                           .limit(keep)
                           .toList();

        return Bounded.bounded(Stream.concat(live.stream(),
                                             newest.stream())
                                     .map(JsonNode::toString)
                                     .collect(Collectors.joining(",", "[", "]")),
                               sealed.size() - newest.size());
    }

    /// An unreadable row is served in every state read it may belong to (#556), so its id comes back more than once; the first one stays.
    private static List<JsonNode> firstOfEachId(List<JsonNode> rows, Set<String> shown) {
        return rows.stream()
                   .filter(row -> shown.add(row.path("id").asString("")))
                   .toList();
    }

    private static String submittedAt(JsonNode row) {
        return row.path("submitted_at")
                  .asString("");
    }

    /// The rows of every body in order; the first body that is not an array ends it (a composite of several causes would lose the exit code, 32).
    private static Result<List<JsonNode>> rowsOf(List<String> bodies) {
        return bodies.stream()
                     .map(QueueBound::rows)
                     .reduce(Result.success(List.of()),
                             QueueBound::join);
    }

    private static Result<List<JsonNode>> join(Result<List<JsonNode>> soFar, Result<List<JsonNode>> next) {
        return soFar.flatMap(rows -> append(rows, next));
    }

    private static Result<List<JsonNode>> append(List<JsonNode> rows, Result<List<JsonNode>> next) {
        return next.map(more -> Stream.concat(rows.stream(),
                                              more.stream())
                                      .toList());
    }

    private static Result<List<JsonNode>> rows(String body) {
        return ProtocolJson.mapper()
                           .readTree(body)
                           .mapError(cause -> ReadFailure.Protocol.protocol("queue",
                                                                            cause.message()))
                           .filter(ReadFailure.Protocol.protocol("queue", "the list is not a JSON array"),
                                   JsonNode::isArray)
                           .map(array -> List.copyOf(array.values()));
    }

    record unused() implements QueueBound {}
}
