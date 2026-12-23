package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// The verdict of `--check` as a person reads it (#553). What was left out is printed by the code `--plan` prints it with.
/// The last line is the verdict and the commit.
public sealed interface CheckText {
    Pattern COMPILER_LINE = Pattern.compile("([^\\s\\[\\]]+\\.java):\\[(\\d+),\\d+\\][ \\t]*([^\\r\\n]*)");

    static String checkText(Proving proving, Decision decision) {
        return Stream.of(doesNotCompile(decision),
                         ProofText.header(proving),
                         jobs(decision),
                         ProofText.leftOut(proving.plan()),
                         ProofText.documents(proving),
                         ProofText.doubts(proving),
                         footer(proving),
                         noJob(proving,
                               decision.noJob()),
                         Stream.of(word(decision.outcome()) + " " + proving.commit()))
                     .flatMap(lines -> lines)
                     .map(line -> line + "\n")
                     .collect(Collectors.joining());
    }

    /// An open proof that is printed is not decided.
    private static String word(Decision.Outcome outcome) {
        return outcome == Decision.Outcome.OPEN
               ? Decision.Outcome.UNDECIDED.name()
               : outcome.name();
    }

    /// The compiler's lines in the install step's first error, said first. The verdict is not changed by them: the same lines
    /// come from a damaged jar. MARKED GUESS: the line is Maven's `File.java:[line,column] message`.
    private static Stream<String> doesNotCompile(Decision decision) {
        return Stream.concat(decision.jobs().stream().flatMap(job -> job.runs()
                                                                        .stream()),
                             decision.noJob().stream().map(Decision.NoJob::run))
                     .flatMap(run -> run.record()
                                        .stream())
                     .flatMap(record -> COMPILER_LINE.matcher(record.summary().firstError()).results())
                     .map(found -> "does not compile: " + found.group(1)
                                  + ":" + found.group(2)
                                  + " " + found.group(3)
                                               .strip())
                     .distinct();
    }

    private static Stream<String> jobs(Decision decision) {
        var jobs = decision.jobs();

        return IntStream.range(0,
                               jobs.size())
                        .boxed()
                        .flatMap(index -> job(jobs.get(index),
                                              index + 1));
    }

    private static Stream<String> job(Decision.Judged judged, int number) {
        var head = "job " + number
                 + ": " + ProofText.what(judged.required().job())
                 + "  " + state(judged.state()) + passedCounts(judged).map(counts -> "  " + counts).or("");

        return Stream.of(Stream.of(head),
                         runs(judged),
                         judged.remarks().stream().map(remark -> "  " + remark))
                     .flatMap(lines -> lines);
    }

    private static String state(Decision.State state) {
        return switch (state) {
            case Decision.State.NotSent _ -> "NOT SENT";
            case Decision.State.Open _ -> "UNFINISHED";
            case Decision.State.Repeat repeat -> "UNDECIDED: a repeat is possible, at " + repeat.memoryGiB() + " GiB";
            case Decision.State.Passed _ -> "PASSED";
            case Decision.State.Failed failed -> "FAILED: " + failed.reason();
            case Decision.State.Undecided undecided -> "UNDECIDED: " + undecided.reason();
        };
    }

    /// The counts of the run that passed the job.
    private static Option<String> passedCounts(Decision.Judged judged) {
        if (! (judged.state() instanceof Decision.State.Passed)) {
            return Option.none();
        }

        return Option.from(judged.runs().stream().filter(run -> passes(judged.required(),
                                                                       run)).findFirst())
                     .flatMap(GroupRun::record)
                     .map(CheckText::counts);
    }

    private static boolean passes(Plan.Required required, GroupRun run) {
        return run.verdict()
                  .filter(Verdict.Passed.class::isInstance)
                  .isPresent() && run.record()
                                     .filter(record -> TestsRan.of(required, record)
                                                               .blockers()
                                                               .isEmpty())
                                     .isPresent();
    }

    private static Stream<String> runs(Decision.Judged judged) {
        return judged.runs()
                     .isEmpty()
               ? Stream.of("  no run")
               : judged.runs()
                       .stream()
                       .map(CheckText::line);
    }

    private static String line(GroupRun run) {
        var what = run.unreadable()
                   ? "could not be read"
                   : run.verdict().map(Verdict::text).or("not finished");

        return "  " + run.ticket()
             + ": " + what + run.record()
                                .flatMap(TicketRecord::cause)
                                .map(cause -> ", cause " + cause)
                                .or("") + run.parent()
                                             .map(parent -> ", parent " + parent)
                                             .or("") + run.original()
                                                          .map(original -> ", replaces " + original)
                                                          .or("") + run.record()
                                                                       .map(record -> ", " + counts(record))
                                                                       .or("");
    }

    private static String counts(TicketRecord record) {
        var modules = record.summary().modules();
        var skipped = modules.stream().mapToInt(ModuleCount::skipped).sum();
        var ran = modules.stream().mapToInt(ModuleCount::testcases).sum() - skipped;

        return ran + " tests ran, " + skipped + " skipped";
    }

    private static Stream<String> footer(Proving proving) {
        var moved = proving.baseMoved().isEmpty()
                    ? Stream.<String> empty()
                    : Stream.of("base modules moved since the branch point (the verdict stays): " + ProofText.modules(proving.baseMoved()));
        var timings = proving.missingTimings().isEmpty()
                      ? Stream.<String> empty()
                      : Stream.of("timing files not at the branch point: " + ProofText.modules(proving.missingTimings()));

        return Stream.of(moved,
                         timings,
                         ProofText.noTest(proving).map(why -> "no test is selected: " + why).stream())
                     .flatMap(lines -> lines);
    }

    private static Stream<String> noJob(Proving proving, List<Decision.NoJob> runs) {
        return runs.isEmpty()
               ? Stream.empty()
               : Stream.concat(Stream.of("runs that no job asks for:"),
                               runs.stream()
                                   .map(noJob -> "  " + noJob.run()
                                                             .ticket()
                                                + ": " + did(noJob.effect())
                                                + "; " + why(proving,
                                                             noJob.run())));
    }

    private static String did(Decision.Effect effect) {
        return switch (effect) {
            case FAILED -> "fails the commit, a test failed in it";
            case HOLDS_OPEN -> "holds the verdict open, it is not finished or could not be read";
            case NONE -> "not counted";
        };
    }

    private static String why(Proving proving, GroupRun run) {
        return run.spec()
                  .map(spec -> why(proving, spec))
                  .or("no job asks for it");
    }

    private static String why(Proving proving, Spec spec) {
        if (!proving.repository().filter(name -> Matching.sameRepository(spec.repo(), name)).isPresent()) {
            return "another repository: " + spec.repo();
        }

        if (!spec.sha().equals(proving.commit())) {
            return "another commit: " + ProofText.shortened(spec.sha());
        }

        if (!spec.kind().text().equals("build")) {
            return "not an ordinary build: " + spec.kind()
                                                   .text();
        }

        return "no job has its arguments, tests, repeat count, network or bootstrap list";
    }

    record unused() implements CheckText {}
}
