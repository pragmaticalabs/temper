package org.pragmatica.temper.v2.protocol.accept;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The body of `POST /api/v1/accepts`: the row without its time (the controller stamps it). Checked as [Accept] is, on every way in.
public record AcceptPost(long pr, String sha, AcceptVerdict verdict, String by, String report) {
    public AcceptPost(long pr, String sha, AcceptVerdict verdict, String by, String report) {
        this.pr = Accept.pr(pr).unwrap();
        this.sha = Accept.sha(sha).unwrap();
        this.verdict = verdict;
        this.by = Accept.text("reviewer", by).unwrap();
        this.report = Accept.text("report", report).unwrap();
        Components.nonNull(this);
    }

    public static Result<AcceptPost> acceptPost(long pr, String sha, AcceptVerdict verdict, String by, String report) {
        return Result.all(Accept.pr(pr),
                          Accept.sha(sha),
                          Accept.text("reviewer", by),
                          Accept.text("report", report))
                     .map((checkedPr, checkedSha, checkedBy, checkedReport) -> new AcceptPost(checkedPr,
                                                                                              checkedSha,
                                                                                              verdict,
                                                                                              checkedBy,
                                                                                              checkedReport));
    }
}
