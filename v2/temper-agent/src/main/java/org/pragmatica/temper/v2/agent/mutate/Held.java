package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// A mutant's launcher, started and blocked: it has run none of the mutant's code and forked nothing, so moving it into the
/// mutant's cgroup takes every descendant along.
public interface Held {
    long pid();
    Result<Unit> release();
    Result<Unit> abort();
    /// The build's exit code once it has ended, `none` while it runs.
    Option<Integer> exitCode();
}
