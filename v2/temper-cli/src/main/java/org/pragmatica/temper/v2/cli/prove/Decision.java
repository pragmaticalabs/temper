package org.pragmatica.temper.v2.cli.prove;

import java.util.List;


/// The verdict on a commit and the state of each job: a function of the jobs, their runs and the repeats allowed alone, without
/// clock, network or printing.
public record Decision(Outcome outcome, List<Judged> jobs) {
    public enum Outcome {
        PASSED,
        FAILED,
        UNDECIDED
    }

    /// The state of one job.
    public sealed interface State {
        record NotSent() implements State {}

        record Open() implements State {}

        record Repeat(int memoryGiB) implements State {}

        record Passed() implements State {}

        record Failed(String reason) implements State {}

        record Undecided(String reason) implements State {}

        static State notSent() {
            return new NotSent();
        }

        static State open() {
            return new Open();
        }

        static State repeat(int memoryGiB) {
            return new Repeat(memoryGiB);
        }

        static State passed() {
            return new Passed();
        }

        static State failed(String reason) {
            return new Failed(reason);
        }

        static State undecided(String reason) {
            return new Undecided(reason);
        }
    }

    /// A job, its state, all its runs oldest first, and the counted classes that did not report but do not block.
    public record Judged(Plan.Required required, State state, List<GroupRun> runs, List<String> remarks) {
        public static Judged judged(Plan.Required required, State state, List<GroupRun> runs, List<String> remarks) {
            return new Judged(required, state, List.copyOf(runs), List.copyOf(remarks));
        }
    }

    public static Decision decision(Outcome outcome, List<Judged> jobs) {
        return new Decision(outcome, List.copyOf(jobs));
    }

    public static Decision decide(Matching matching, int repeatsAllowed) {
        return decision(Outcome.UNDECIDED,
                        matching.jobs()
                                .stream()
                                .map(job -> Judged.judged(job.required(),
                                                          State.notSent(),
                                                          job.runs(),
                                                          List.of()))
                                .toList());
    }
}
