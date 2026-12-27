package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;
import org.pragmatica.temper.v2.protocol.wait.WaitSubject;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The wait engine (D:1394-1405): no process, no argv, no clock of its own. It reads every ticket at the start and then every
/// [#POLL] ([#RETRY] while a read fails), checks its parent before the reads of each poll, and ends on the first of: the parent changed (22), a ticket read failed
/// `unreachLimit` times in a row (21), a read that cannot heal (`ReadFailure.heals()`: an answer this CLI cannot read 32, a refused
/// key 31, a missing route 30), every ticket terminal, or the deadline (24 when a ticket is then host-silent, else 20). The end
/// always yields a `WaitResult`, through the protocol's own factory: the result file is the contract of every exit (F3).
public sealed interface Waiter {
    /// How late a wait may notice an end. One read of one ticket is one small request.
    Duration POLL = Duration.ofSeconds(3);
    /// The pause while a read of a subject fails: `unreachLimit` failures in a row must outlast a restart of the controller.
    Duration RETRY = Duration.ofSeconds(60);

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
        private record Round(List<SubjectState> subjects, Option<WaitEnd> end) {}

        Result<WaitResult> loop() {
            var subjects = SubjectState.initial(spec.ticketIds(), at(started));

            while (true) {
                var round = poll(subjects);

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

                var pause = pause(subjects);

                sleeper.sleep(remaining.compareTo(pause) < 0
                              ? remaining
                              : pause);
            }
        }

        private static Duration pause(List<SubjectState> subjects) {
            return subjects.stream()
                           .anyMatch(subject -> !subject.terminal() && subject.failures() > 0)
                   ? RETRY
                   : POLL;
        }

        private Round poll(List<SubjectState> subjects) {
            if (!parent.equals(parents.parent()) || parent.isEmpty()) {
                return new Round(subjects, some(WaitEnd.ORPHANED));
            }

            var at = at(clock.instant());
            var updated = new ArrayList<SubjectState>();

            for (var subject : subjects) {
                var read = subject.terminal()
                           ? subject
                           : readOne(subject, at);

                updated.add(read);
                var end = endOf(read);

                if (end.isPresent()) {
                    updated.addAll(subjects.subList(updated.size(), subjects.size()));

                    return new Round(List.copyOf(updated), end);
                }
            }

            return new Round(List.copyOf(updated), none());
        }

        private SubjectState readOne(SubjectState subject, UtcInstant at) {
            return reads.ticket(subject.ticketId())
                        .fold(cause -> failed(subject, cause),
                              reading -> subject.read(reading, at));
        }

        /// The one table (`ReadFailure`): what cannot heal ends the wait at once, with its own end (32, 31, 30); the rest is counted.
        private static SubjectState failed(SubjectState subject, Cause cause) {
            return switch (cause) {
                case ReadFailure failure when!failure.heals() -> subject.halted(failure.end());
                default -> subject.failed();
            };
        }

        private Option<WaitEnd> endOf(SubjectState subject) {
            return subject.halted()
                          .isPresent()
                   ? subject.halted()
                   : subject.failures() >= spec.unreachLimit()
                     ? some(WaitEnd.UNREACH)
                     : none();
        }

        private Result<WaitResult> finish(WaitEnd end, List<SubjectState> subjects) {
            var shown = subjects.stream().map(subject -> subject.subjectIn(unfinishedUnder(end, subject))).toList();
            var alarms = Stream.concat(reads.alarms().fold(cause -> List.<String> of(),
                                                           found -> found).stream(),
                                       unreadableLines(shown).stream())
                               .toList();

            return WaitResult.waitResult(end, shown, alarms, at(started), at(clock.instant()));
        }

        private WaitOutcome unfinishedUnder(WaitEnd end, SubjectState subject) {
            return switch (end) {
                case ORPHANED -> WaitOutcome.ORPHANED;
                case PROTOCOL -> haltedOr(subject, WaitOutcome.PROTOCOL);
                case USAGE -> haltedOr(subject, WaitOutcome.USAGE);
                case AUTH -> haltedOr(subject, WaitOutcome.AUTH);
                case UNREACH -> subject.failures() >= spec.unreachLimit()
                                ? WaitOutcome.UNREACH
                                : pending(subject);
                default -> pending(subject);
            };
        }

        private static WaitOutcome haltedOr(SubjectState subject, WaitOutcome halted) {
            return subject.halted()
                          .isPresent()
                   ? halted
                   : pending(subject);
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

    /// One line per unreadable subject (#556), for the answer and the result file, whose shape has no field of its own for it
    /// (MARKED GUESS: carried as an alarm line). A subject observed terminal with no verdict is unreadable, and only that one.
    static List<String> unreadableLines(List<WaitSubject> subjects) {
        return subjects.stream()
                       .filter(subject -> subject.observedAt()
                                                 .isPresent() && subject.verdict()
                                                                        .isEmpty())
                       .map(subject -> subject.subject() + " unreadable")
                       .toList();
    }

    record unused() implements Waiter {}
}
