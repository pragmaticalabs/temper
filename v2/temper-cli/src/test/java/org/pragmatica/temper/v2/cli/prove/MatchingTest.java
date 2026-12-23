package org.pragmatica.temper.v2.cli.prove;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.SubmitVerbs;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.FILE;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.file;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.input;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.plan;

/// Which runs belong to a job: the spec `temper build` makes of its arguments, but for memory, time limit and host.
class MatchingTest {
    private static final String REPO = "owner/repo";
    private static final String SHA = "a".repeat(40);
    private static final String MAVEN = "-- -pl split test";
    private static final String FLAGS = "--mem 4 --deadline 30 --bootstrap lib --tests ATest ";

    /// A job with the given flags and Maven words, so that every row differs from it in one thing.
    private static Plan.Required job() {
        var planned = plan(input(file(FILE), "split/src/S.java")).required().getFirst();

        return Plan.Required.required(Plan.Job.job(List.of("split"),
                                                   Option.some(1),
                                                   4,
                                                   30,
                                                   words("--bootstrap lib --tests ATest " + MAVEN)),
                                      planned.counted(),
                                      planned.unread());
    }

    private static List<String> words(String line) {
        return List.of(line.split(" "));
    }

    private static RawSpec submitted(String line, String repo, String sha) {
        return SubmitVerbs.buildSpec(words(line), repo, sha).unwrap();
    }

    private static Spec spec(RawSpec raw) {
        return Spec.parse(raw, 1L << 40).unwrap();
    }

    private static GroupRun run(String ticket, long at, Option<Spec> spec) {
        return GroupRun.groupRun(ticket, at, spec, Option.none(), Option.none(), false);
    }

    private static Matching matched(GroupRun... runs) {
        return Matching.matched(List.of(job()), List.of(runs), REPO, SHA).unwrap();
    }

    private static boolean counted(Spec spec) {
        return !matched(run("t1", 1, Option.some(spec))).jobs().getFirst().runs().isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"--mem 4 --deadline 30 --bootstrap lib --tests ATest -- -pl split test -X",
                            "--mem 4 --deadline 30 --bootstrap lib --tests BTest -- -pl split test",
                            "--mem 4 --deadline 30 --bootstrap lib --tests ATest --its XIT -- -pl split test",
                            "--mem 4 --deadline 30 --bootstrap lib --tests ATest --repeat 2 -- -pl split test",
                            "--mem 4 --deadline 30 --bootstrap lib --tests ATest --net isolated -- -pl split test",
                            "--mem 4 --deadline 30 --bootstrap tool --tests ATest -- -pl split test",
                            "--mem 4 --deadline 30 --tests ATest -- -pl split test"})
    void differs_byWhatIsBuilt(String line) {
        assertThat(counted(spec(submitted(line, REPO, SHA)))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {FLAGS + MAVEN,
                            "--mem 16 --deadline 30 --bootstrap lib --tests ATest -- -pl split test",
                            "--mem 4 --deadline 90 --bootstrap lib --tests ATest -- -pl split test",
                            FLAGS + "--host h1 " + MAVEN,
                            FLAGS + "--fresh " + MAVEN,
                            FLAGS + "--exclusive " + MAVEN})
    void belongs_whateverMemoryTimeOrHostItHad(String line) {
        assertThat(counted(spec(submitted(line, REPO, SHA)))).isTrue();
    }

    @Test
    void differs_byRepositoryCommitAndKind() {
        var line = FLAGS + MAVEN;
        assertThat(counted(spec(submitted(line, "owner/other", SHA)))).isFalse();
        assertThat(counted(spec(submitted(line, REPO, "b".repeat(40))))).isFalse();
        var bare = Plan.Required.required(Plan.Job.job(List.of("split"), Option.none(), 4, 30, words(MAVEN)),
                                          job().counted(),
                                          job().unread());
        var plain = submitted("--mem 4 --deadline 30 " + MAVEN, REPO, SHA);
        var exec = RawSpec.rawSpec(REPO, SHA, "exec", plain.args(), List.of(), List.of(), plain.memGiB(), 1, false, List.of(), false,
                                   plain.net(), plain.runDeadlineSeconds(), Option.none());
        var found = Matching.matched(List.of(bare),
                                     List.of(run("t1", 1, Option.some(spec(plain))), run("t2", 2, Option.some(spec(exec)))),
                                     REPO,
                                     SHA)
                            .unwrap();

        assertThat(found.unmatched().stream().map(Matching.Unmatched::run).toList()).extracting(GroupRun::ticket).containsExactly("t2");
    }

    @Test
    void lists_oldestFirst_andNamesWhatIsNotCounted() {
        var own = spec(submitted(FLAGS + MAVEN, REPO, SHA));
        var other = spec(submitted(FLAGS + MAVEN, REPO, "b".repeat(40)));
        var found = matched(run("t2", 2, Option.some(own)), run("t9", 3, Option.some(other)), run("t1", 1, Option.some(own)),
                            run("t0", 4, Option.none()));

        assertThat(found.jobs().getFirst().runs()).extracting(GroupRun::ticket).containsExactly("t1", "t2", "t0");
        assertThat(found.unmatched().stream().map(Matching.Unmatched::run).toList()).extracting(GroupRun::ticket).containsExactly("t9");
    }

    @Test
    void takes_aRefusedSubmitForNoRun_andOnlyThat() {
        var refused = Option.<Verdict> some(Verdict.Refused.refused(RefusalReason.BUDGET_OVER_SCORE_BOUND));
        var own = Option.some(spec(submitted(FLAGS + MAVEN, REPO, SHA)));
        var found = matched(GroupRun.groupRun("t1", 1, Option.none(), refused, Option.none(), false),
                            GroupRun.groupRun("t2", 2, Option.none(), Option.some(Verdict.Cancelled.cancelled()), Option.none(), false),
                            GroupRun.groupRun("t3", 3, own, refused, Option.none(), false));

        assertThat(found.jobs().getFirst().runs()).extracting(GroupRun::ticket).containsExactly("t2", "t3");
        assertThat(found.unmatched()).singleElement().isInstanceOf(Matching.Unmatched.Other.class);
    }

    @Test
    void makes_aSpecForEveryJobOfAPlan() {
        var required = plan(input(file(FILE), "lib/src/L.java")).required();

        assertThat(Matching.matched(required, List.of(), REPO, SHA).unwrap().jobs()).hasSameSizeAs(required);
    }
}
