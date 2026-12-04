package org.pragmatica.temper.v2.cli.github;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.gate.Accepts;
import org.pragmatica.temper.v2.cli.gate.AcceptsError;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;

/// An in-memory Accepts for command tests: answers one scripted row (or failure) to `find`, one scripted answer to `post`.
final class FixedAccepts implements Accepts {
    final List<AcceptPost> posted = new ArrayList<>();
    private final Result<Option<Accept>> found;
    private final Result<AcceptAnswer> answer;

    FixedAccepts(Result<Option<Accept>> found, Result<AcceptAnswer> answer) {
        this.found = found;
        this.answer = answer;
    }

    static FixedAccepts holding(Accept row) {
        return new FixedAccepts(Result.success(Option.some(row)), AcceptsError.Protocol.protocol("no post").result());
    }

    static FixedAccepts empty() {
        return new FixedAccepts(Result.success(Option.none()), AcceptsError.Protocol.protocol("no post").result());
    }

    static FixedAccepts finding(AcceptsError error) {
        return new FixedAccepts(error.result(), error.result());
    }

    static FixedAccepts posting(Result<AcceptAnswer> answer) {
        return new FixedAccepts(Result.success(Option.none()), answer);
    }

    @Override
    public Result<Option<Accept>> find(long pr, String sha) {
        return found;
    }

    @Override
    public Result<AcceptAnswer> post(AcceptPost post) {
        posted.add(post);
        return answer;
    }
}
