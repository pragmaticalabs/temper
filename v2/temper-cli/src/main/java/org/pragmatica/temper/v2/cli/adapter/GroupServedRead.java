package org.pragmatica.temper.v2.cli.adapter;

import java.time.Instant;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.prove.GroupRun;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import tools.jackson.databind.JsonNode;


/// A CLI-local MIRROR of one row of temperd's lane list, as `temper prove --check` reads it (#553). Nothing that is not
/// understood may help a PASSED: a row that does not decode, that the controller cannot decode (`UNREADABLE`), that has no
/// submission time, or whose record lacks `findings_absent`, is kept as an unreadable run of every job; none is dropped. A run
/// that says PASSED without saying what ran is the verdict rule's to refuse.
public record GroupServedRead(String id,
                              Option<UtcInstant> submittedAt,
                              Option<String> state,
                              Option<Spec> spec,
                              Option<TicketRecord> record,
                              Option<Verdict> verdict,
                              Option<String> original,
                              Option<String> parent) {
    private static final String UNREADABLE = "UNREADABLE";
    private static final String FINDINGS_ABSENT = "findings_absent";
    private static final String NOT_AN_ARRAY = "the list is not a JSON array";

    /// A constructor has no failure channel but an exception; the JSON read turns it into a failed read of this row.
    public GroupServedRead(String id,
                           Option<UtcInstant> submittedAt,
                           Option<String> state,
                           Option<Spec> spec,
                           Option<TicketRecord> record,
                           Option<Verdict> verdict,
                           Option<String> original,
                           Option<String> parent) {
        this.id = id;
        this.submittedAt = submittedAt;
        this.state = state;
        this.spec = spec;
        this.record = record;
        this.verdict = verdict;
        this.original = original;
        this.parent = parent;
        Components.nonNull(this);
    }

    /// The runs of a group, in the order served. A group nobody submitted to is an empty list; a body that is not an array
    /// is a protocol failure, 32.
    public static Result<List<GroupRun>> group(String body) {
        return ProtocolJson.mapper()
                           .readTree(body)
                           .mapError(cause -> ReadFailure.Protocol.protocol("group",
                                                                            cause.message()))
                           .filter(ReadFailure.Protocol.protocol("group", NOT_AN_ARRAY),
                                   JsonNode::isArray)
                           .map(array -> array.values()
                                              .stream()
                                              .map(GroupServedRead::run)
                                              .toList());
    }

    private static GroupRun run(JsonNode row) {
        return lacksFindings(row.path("record"))
               ? unread(row)
               : decoded(row);
    }

    /// The protocol mapper reads a missing `findings_absent` as none, and none says the class list is complete. So a record
    /// that does not carry the key is not understood; the key with `null` is the ordinary way to say none.
    private static boolean lacksFindings(JsonNode record) {
        return record.isObject() && !record.has(FINDINGS_ABSENT);
    }

    private static GroupRun decoded(JsonNode row) {
        return ProtocolJson.mapper()
                           .readString(row.toString(),
                                       GroupServedRead.class)
                           .map(GroupServedRead::groupRun)
                           .or(() -> unread(row));
    }

    private static GroupRun unread(JsonNode row) {
        return GroupRun.groupRun(row.path("id").asString("?"),
                                 0,
                                 Option.none(),
                                 Option.none(),
                                 Option.none(),
                                 true);
    }

    private GroupRun groupRun() {
        return GroupRun.groupRun(id,
                                 submittedAt.map(UtcInstant::value).map(Instant::toEpochMilli).or(0L),
                                 spec,
                                 verdict,
                                 record,
                                 unreadable(),
                                 original,
                                 parent);
    }

    private boolean unreadable() {
        return submittedAt.isEmpty() || state.filter(UNREADABLE::equals)
                                             .isPresent();
    }
}
