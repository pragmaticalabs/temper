package org.pragmatica.temper.v2.protocol.verdict;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The parenthesised part of `FAILED(...)` (VR1 rules 4, 6, 7, 8; exit table 10). `control-red` (rule 7, a mutate unit that exited with the control-red
/// code and recorded no kill verdict, C-S6-SPLIT G6) has its own wait code, 16. `no-output` (rule 12, #596): `job.sh` ended a job that hung and could not prove that no test ran, so a hanging test stays a failure of the commit.
public enum FailureKind implements WireName {
    TIMEOUT("timeout"),
    OOM("oom"),
    TESTS("tests"),
    RC("rc"),
    MISSING_CLASSES("missing-classes"),
    CONTROL_RED("control-red"),
    NO_OUTPUT("no-output");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown failure kind: %s");
    private final String text;
    FailureKind(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<FailureKind> failureKind(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
