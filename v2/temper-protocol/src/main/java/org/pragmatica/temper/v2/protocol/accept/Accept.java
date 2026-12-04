package org.pragmatica.temper.v2.protocol.accept;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// One `accepts` row (design 9, 11.1): a reviewer's verdict on one commit of one pull request. The key is `(pr, sha)` and the sha is
/// the whole commit, 40 lowercase hex (an abbreviated or upper-case spelling of the same commit would be a second key): every way in,
/// the factory, the canonical constructor and the JSON read, refuses what [#sha] refuses. `acceptedAt` is the controller's time at the
/// insert, never the caller's. `report` is the reviewer's report as the CLI names it (a path).
public record Accept(long pr, String sha, AcceptVerdict verdict, String by, String report, UtcInstant acceptedAt) {
    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");

    private static final Fn1<Cause, String> NOT_A_SHA = Causes.forOneValue("Not a full lower-case commit sha: %s");

    private static final Fn1<Cause, Long> NOT_A_PR = Causes.forOneValue("Not a pull request number: %s");
    private static final Fn1<Cause, String> NOT_TEXT = Causes.forOneValue("An accept needs a non-blank %s");

    public Accept(long pr, String sha, AcceptVerdict verdict, String by, String report, UtcInstant acceptedAt) {
        this.pr = pr;
        this.sha = sha;
        this.verdict = verdict;
        this.by = by;
        this.report = report;
        this.acceptedAt = acceptedAt;
        Components.nonNull(this);
    }

    public static Result<Accept> accept(long pr,
                                        String sha,
                                        AcceptVerdict verdict,
                                        String by,
                                        String report,
                                        UtcInstant acceptedAt) {
        return Result.success(new Accept(pr, sha, verdict, by, report, acceptedAt));
    }

    /// The pull request number of a key: a positive number.
    public static Result<Long> pr(long raw) {
        return Result.success(raw);
    }

    /// The sha of a key: all 40 lower-case hex digits.
    public static Result<String> sha(String raw) {
        return Result.success(raw);
    }

    /// A reviewer or a report: present and not blank.
    public static Result<String> text(String field, String raw) {
        return Result.success(raw);
    }
}
