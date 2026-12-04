package org.pragmatica.temper.v2.protocol.accept;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// The body of `POST /api/v1/accepts`: the row without its time (the controller stamps it). Checked as [Accept] is, on every way in.
public record AcceptPost(long pr, String sha, AcceptVerdict verdict, String by, String report) {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    public AcceptPost(long pr, String sha, AcceptVerdict verdict, String by, String report) {
        this.pr = pr;
        this.sha = sha;
        this.verdict = verdict;
        this.by = by;
        this.report = report;
        Components.nonNull(this);
    }

    public static Result<AcceptPost> acceptPost(long pr, String sha, AcceptVerdict verdict, String by, String report) {
        return Result.success(new AcceptPost(pr, sha, verdict, by, report));
    }

    /// The post a request body states, or the refusal of its first bad part.
    public static Result<AcceptPost> parse(String json) {
        return MAPPER.readString(json, AcceptPost.class);
    }
}
