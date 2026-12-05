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

    private static final Fn1<Cause, String> NOT_A_PR = Causes.forOneValue("Not a pull request number: %s");
    private static final Fn1<Cause, String> NOT_TEXT = Causes.forOneValue("An accept needs a non-blank %s");

    public Accept(long pr, String sha, AcceptVerdict verdict, String by, String report, UtcInstant acceptedAt) {
        this.pr = pr(pr).unwrap();
        this.sha = sha(sha).unwrap();
        this.verdict = verdict;
        this.by = text("reviewer", by).unwrap();
        this.report = text("report", report).unwrap();
        this.acceptedAt = acceptedAt;
        Components.nonNull(this);
    }

    public static Result<Accept> accept(long pr,
                                        String sha,
                                        AcceptVerdict verdict,
                                        String by,
                                        String report,
                                        UtcInstant acceptedAt) {
        return Result.all(pr(pr), sha(sha), text("reviewer", by), text("report", report)).map((checkedPr, checkedSha, checkedBy, checkedReport) -> new Accept(checkedPr,
                                                                                                                                                              checkedSha,
                                                                                                                                                              verdict,
                                                                                                                                                              checkedBy,
                                                                                                                                                              checkedReport,
                                                                                                                                                              acceptedAt));
    }

    /// The pull request number of a key: a positive number.
    public static Result<Long> pr(long raw) {
        return raw > 0
               ? Result.success(raw)
               : NOT_A_PR.apply(String.valueOf(raw)).result();
    }

    /// The sha of a key: all 40 lower-case hex digits.
    public static Result<String> sha(String raw) {
        return Verify.ensure(raw, Verify.Is::present, NOT_A_SHA).flatMap(text -> Verify.ensure(text,
                                                                                               Verify.Is::matches,
                                                                                               SHA,
                                                                                               NOT_A_SHA));
    }

    /// A reviewer or a report: present and not blank.
    public static Result<String> text(String field, String raw) {
        return Verify.ensure(raw,
                             Verify.Is::present,
                             NOT_TEXT.apply(field))
                     .flatMap(text -> Verify.ensure(text,
                                                    value -> !value.isBlank(),
                                                    NOT_TEXT.apply(field)));
    }
}
