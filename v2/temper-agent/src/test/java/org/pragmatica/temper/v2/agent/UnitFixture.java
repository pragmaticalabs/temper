package org.pragmatica.temper.v2.agent;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// Offers of every unit-shaping kind, for the unit-layer tests: one place that builds a `Spec` of a kind, exclusivity, net and
/// run deadline.
final class UnitFixture {
    static final long GIB = 1L<< 30;
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final String UID = "1001";
    static final String SCRIPT = "/opt/temper/job.sh";

    private UnitFixture() {}

    record Shape(String kind, boolean exclusive, String net, Option<Integer> deadline) {}

    /// Every `JobKind` x `exclusive` x `net` x run-deadline combination a unit can be started with.
    static List<Shape> shapes() {
        return Stream.of("build", "mutate", "exec")
                     .flatMap(kind -> Stream.of(false, true).flatMap(exclusive -> Stream.of("host", "isolated").flatMap(net -> Stream.of(Option.some(60),
                                                                                                                                         Option.some(3600))
                                                                                                                                     .map(deadline -> new Shape(kind,
                                                                                                                                                                exclusive,
                                                                                                                                                                net,
                                                                                                                                                                deadline)))))
                     .toList();
    }

    static Offer offer(Shape shape, long budget) {
        return offer("t00000000001", shape, budget, List.of("verify"));
    }

    static Offer offer(String kind, long budget) {
        return offer("t00000000001", new Shape(kind, false, "host", Option.some(600)), budget, List.of("verify"));
    }

    static Offer offer(String id, Shape shape, long budget, List<String> args) {
        return offer("pragmaticalabs/temper", id, shape, budget, args);
    }

    static Offer offerOf(String repo) {
        return offer(repo,
                     "t00000000001",
                     new Shape("build", false, "host", Option.some(600)),
                     2 * GIB,
                     List.of("verify"));
    }

    private static Offer offer(String repo, String id, Shape shape, long budget, List<String> args) {
        var spec = Spec.parse(RawSpec.rawSpec(repo,
                                              SHA,
                                              shape.kind(),
                                              args,
                                              List.of(),
                                              List.of(),
                                              Option.none(),
                                              1,
                                              false,
                                              shape.kind().equals("mutate")
                                              ? List.of("m1")
                                              : List.of(),
                                              shape.exclusive(),
                                              shape.net(),
                                              shape.deadline()),
                              64 * GIB)
                       .unwrap();

        return Offer.offer(TicketId.fromWire(id),
                           1,
                           spec,
                           budget,
                           UtcInstant.fromWire("2026-12-03T12:00:00Z"),
                           "source-sha256");
    }

    static Offer withoutRunDeadline(String kind, long budget) {
        return offer("t00000000001", new Shape(kind, false, "host", Option.none()), budget, List.of("verify"));
    }

    static String messageOf(Result<?> result) {
        return result.fold(Cause::message, ok -> "");
    }

    static Cause causeOf(Result<?> result) {
        return result.fold(cause -> cause, ok -> null);
    }

    /// The `systemd-run` vector of the offer's unit: the start over the offer's id, budget and spec.
    static Result<List<String>> vector(UnitArgv argv, Offer offer) {
        return argv.start(offer.id(),
                          offer.budget(),
                          offer.spec(),
                          Option.some(offer.source()));
    }

    /// The identity of the unit the offer started, recorded.
    static Result<UnitIdentity> started(UnitStarter starter, Offer offer) {
        return starter.start(offer.id(),
                             offer.budget(),
                             offer.spec(),
                             Option.some(offer.source()));
    }
}
