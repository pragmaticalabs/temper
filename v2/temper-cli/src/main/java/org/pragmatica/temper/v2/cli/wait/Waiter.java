package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The wait engine (D:1394-1405): no process, no argv, no clock of its own. It reads every ticket at the start and then every
/// 60 s, checks its parent before the reads of each poll, and ends on the first of: the parent changed (22), a ticket read failed
/// `unreachLimit` times in a row (21), an answer this CLI cannot read (32), every ticket terminal, or the deadline (24 when a
/// ticket is then host-silent, else 20). A read that cannot heal (a refused key 31, a missing route 30: `ReadFailure.heals()`)
/// ends the wait at once with that failure and no result (no `WaitEnd` carries 30 or 31; MARKED GUESS). The end always yields a `WaitResult`, through the protocol's own factory.
public sealed interface Waiter {
    Duration POLL = Duration.ofSeconds(60);

    static Result<WaitResult> run(WaitSpec spec,
                                  InstantSource clock,
                                  Sleeper sleeper,
                                  ParentSource parents,
                                  Reads reads) {
        var started = clock.instant();

        return new Engine(spec, clock, sleeper, parents, reads, parents.parent(), started).loop();
    }

    /// One wait in progress. `parent` is the parent at the start: the poll that finds another (or none) ends the wait.
    record Engine(WaitSpec spec,
                  InstantSource clock,
                  Sleeper sleeper,
                  ParentSource parents,
                  Reads reads,
                  Option<Parent> parent,
                  Instant started) implements Waiter {
        /// What the reads of one poll came to: the subjects so far and why the wait must end now, if it must.
        private record Round(List<SubjectState> subjects, Option<WaitEnd> end, Option<ReadFailure> refused) {}

        /// One read of one subject: its state after the read and the failure that ends the wait at once, if the read had one
        /// that cannot heal (a refused key, a missing route).
        private record Step(SubjectState subject, Option<ReadFailure> refused) {}

        Result<WaitResult> loop() {
            var subjects = SubjectState.initial(spec.ticketIds(), at(started));

            while (true) {
                var round = poll(subjects);

                if (round.refused().isPresent()) {
                    return round.refused()
                                .map(failure -> failure.<WaitResult> result())
                                .unwrap();
                }

                if (round.end().isPresent()) {
                    return finish(round.end().or(WaitEnd.DEADLINE),
                                  round.subjects());
                }

                subjects = round.subjects();
                if (subjects.stream().allMatch(SubjectState::terminal)) {
                    return finish(WaitEnd.ALL_TERMINAL, subjects);
                }

                var remaining = Duration.between(clock.instant(),
                                                 started.plus(spec.deadline()));

                if (!remaining.isPositive()) {
                    return finish(WaitEnd.DEADLINE, subjects);
                }

                sleeper.sleep(remaining.compareTo(POLL) < 0
                              ? remaining
                              : POLL);
            }
        }

        private Round poll(List<SubjectState> subjects) {
            if (!parent.equals(parents.parent()) || parent.isEmpty()) {
                return new Round(subjects, some(WaitEnd.ORPHANED), none());
            }

            var at = at(clock.instant());
            var updated = new ArrayList<SubjectState>();

            for (var subject : subjects) {
                var step = subject.terminal()
                           ? new Step(subject, none())
                           : readOne(subject, at);

                updated.add(step.subject());
                var end = endOf(step.subject());

                if (end.isPresent() || step.refused().isPresent()) {
                    updated.addAll(subjects.subList(updated.size(), subjects.size()));

                    return new Round(List.copyOf(updated), end, step.refused());
                }
            }

            return new Round(List.copyOf(updated), none(), none());
        }

        private Step readOne(SubjectState subject, UtcInstant at) {
            return reads.ticket(subject.ticketId())
                        .fold(cause -> failed(subject, cause),
                              reading -> new Step(subject.read(reading, at),
                                                  none()));
        }

        /// The one table (`ReadFailure`): an unreadable answer is 32, what cannot heal ends the wait at once, the rest is counted.
        private static Step failed(SubjectState subject, Cause cause) {
            return switch (cause) {
                case ReadFailure.Protocol _ -> new Step(subject.unreadableAnswer(), none());
                case ReadFailure failure when!failure.heals() -> new Step(subject, some(failure));
                default -> new Step(subject.failed(), none());
            };
        }

        private Option<WaitEnd> endOf(SubjectState subject) {
            return subject.unreadable()
                   ? some(WaitEnd.PROTOCOL)
                   : subject.failures() >= spec.unreachLimit()
                     ? some(WaitEnd.UNREACH)
                     : none();
        }

        private Result<WaitResult> finish(WaitEnd end, List<SubjectState> subjects) {
            var alarms = reads.alarms().fold(cause -> List.<String> of(), found -> found);
            var shown = subjects.stream().map(subject -> subject.subjectIn(unfinishedUnder(end, subject))).toList();

            return WaitResult.waitResult(end, shown, alarms, at(started), at(clock.instant()));
        }

        private WaitOutcome unfinishedUnder(WaitEnd end, SubjectState subject) {
            return switch (end) {
                case ORPHANED -> WaitOutcome.ORPHANED;
                case PROTOCOL -> subject.unreadable()
                                 ? WaitOutcome.PROTOCOL
                                 : pending(subject);
                case UNREACH -> subject.failures() >= spec.unreachLimit()
                                ? WaitOutcome.UNREACH
                                : pending(subject);
                default -> pending(subject);
            };
        }

        private static WaitOutcome pending(SubjectState subject) {
            return subject.hostSilent()
                   ? WaitOutcome.HOST_SILENT
                   : WaitOutcome.DEADLINE;
        }

        private static UtcInstant at(Instant instant) {
            return UtcInstant.utcInstant(instant).unwrap();
        }
    }

    record unused() implements Waiter {}
}
