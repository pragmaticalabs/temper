package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// What a ticket runs (§2, term 2): `build` (Maven args plus a selection), `mutate` (a spec), `exec` (argv) or `script` (#550: one file of the commit and its argv).
public enum JobKind implements WireName {
    BUILD("build"),
    MUTATE("mutate"),
    EXEC("exec"),
    SCRIPT("script");
    private static final long BUILD_BUDGET = 4L<< 30;
    private static final long EXEC_BUDGET = 1L<< 30;
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown job kind: %s");
    private final String text;
    JobKind(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    /// The wire name, so a refusal's message reads `script`, as the caller typed it, not the constant's name.
    @Override
    public String toString() {
        return text;
    }
    /// #550: whether an agent must report the kind in its poll (`PollBody.kinds`) before it is offered one. An agent built before the kind existed decodes the whole
    /// poll answer at once and fails on a kind it does not know, so an unasked offer would cost it every poll, not one ticket. The kinds every agent has always run are
    /// not announced. The switch names every constant and has no `default`, so a new kind does not compile until it is classified here.
    public boolean announced() {
        return switch (this) {
            case BUILD, MUTATE, EXEC -> false;
            case SCRIPT -> true;
        };
    }
    /// The memory, in bytes, of a spec with no `--mem` (#475).
    public long defaultBudget() {
        return this == EXEC
               ? EXEC_BUDGET
               : BUILD_BUDGET;
    }
    public static Result<JobKind> jobKind(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
