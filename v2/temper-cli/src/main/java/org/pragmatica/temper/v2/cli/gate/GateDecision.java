package org.pragmatica.temper.v2.cli.gate;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.github.PullState;
import org.pragmatica.temper.v2.cli.github.PullView;
import org.pragmatica.temper.v2.cli.github.RequiredChecks;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;


/// The gate's verdict on one pull request at one sha (D:1335-1340), pure over what was read: GO only when an ACCEPT row exists for this
/// pull request at exactly this sha, the pull request is open on the base with this sha as its head, and every required check is green.
/// Every failing condition is its own reason. A draft is not one (G5: the enqueue readies it after a GO), and nothing required is a NO (G6).
public sealed interface GateDecision {
    record Go() implements GateDecision {
        static Go go() {
            return new Go();
        }
    }

    record No(List<String> reasons) implements GateDecision {
        static No no(List<String> reasons) {
            return new No(reasons);
        }
    }

    static GateDecision decide(long pr,
                               String sha,
                               Option<Accept> accept,
                               PullView pull,
                               String base,
                               RequiredChecks checks) {
        var reasons = Stream.of(acceptReasons(pr, sha, accept),
                                openReasons(pull),
                                baseReasons(pull, base),
                                headReasons(pull, sha),
                                checkReasons(checks))
                            .flatMap(List::stream)
                            .toList();

        return reasons.isEmpty()
               ? Go.go()
               : No.no(reasons);
    }

    /// The row counts only when it is this pull request's at this sha: the controller's lookup is keyed the same way, and this does not trust it.
    private static List<String> acceptReasons(long pr, String sha, Option<Accept> accept) {
        return accept.filter(row -> row.pr() == pr && row.sha()
                                                         .equals(sha))
                     .fold(() -> List.of("no-accept-at-sha"),
                           row -> row.verdict() == AcceptVerdict.ACCEPT
                                  ? List.<String> of()
                                  : List.of("rejected-at-sha"));
    }

    private static List<String> openReasons(PullView pull) {
        return pull.state() == PullState.OPEN
               ? List.of()
               : List.of("pull-not-open");
    }

    private static List<String> baseReasons(PullView pull, String base) {
        return pull.baseRef()
                   .equals(base)
               ? List.of()
               : List.of("wrong-base");
    }

    private static List<String> headReasons(PullView pull, String sha) {
        return pull.headOid()
                   .equals(sha)
               ? List.of()
               : List.of("head-moved");
    }

    private static List<String> checkReasons(RequiredChecks checks) {
        return switch (checks) {
            case RequiredChecks.Green _ -> List.of();
            case RequiredChecks.Pending _ -> List.of("checks-pending");
            case RequiredChecks.Red _ -> List.of("checks-red");
            case RequiredChecks.NoneRequired _ -> List.of("no-required-checks");
        };
    }
}
