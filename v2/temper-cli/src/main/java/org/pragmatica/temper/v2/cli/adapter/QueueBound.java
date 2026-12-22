package org.pragmatica.temper.v2.cli.adapter;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Bounded;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import tools.jackson.databind.JsonNode;


/// The default `temper queue` (#504): every live row as served, then the newest `keep` sealed rows by `submitted_at`. Rows are
/// printed as the controller served them (the same objects, only fewer); a body that is not a JSON array is a protocol failure (32).
public sealed interface QueueBound {
    static Result<Bounded> bounded(List<String> live, String sealed, int keep) {
        return Result.all(rowsOf(live),
                          rowsOf(List.of(sealed)))
                     .map((liveRows, sealedRows) -> assemble(liveRows, sealedRows, keep));
    }

    private static Bounded assemble(List<JsonNode> live, List<JsonNode> sealed, int keep) {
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

    private static String submittedAt(JsonNode row) {
        return row.path("submitted_at")
                  .asString("");
    }

    private static Result<List<JsonNode>> rowsOf(List<String> bodies) {
        return Result.allOf(bodies.stream().map(QueueBound::rows).toList()).map(lists -> lists.stream()
                                                                                              .flatMap(List::stream)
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
