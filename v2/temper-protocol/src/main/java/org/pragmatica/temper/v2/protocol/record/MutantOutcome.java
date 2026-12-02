package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import com.fasterxml.jackson.annotation.JsonValue;

/// A mutate row's outcome (MU3): `RED`, `KILLED-ELSEWHERE`, `TIMEOUT` and `SURVIVED` carry a verdict; the others carry none,
/// so a row with one of them is not evidence and its mutant is not done. `OOM` is a mutant build killed at its own `m-<mid>/`
/// limit: not test evidence, a re-run with a larger `--mem` decides it.
public enum MutantOutcome implements WireName {
    RED("RED", true),
    KILLED_ELSEWHERE("KILLED-ELSEWHERE", true),
    TIMEOUT("TIMEOUT", true),
    SURVIVED("SURVIVED", true),
    APPLY_INVALID("APPLY-INVALID", false),
    COMPILE_ERROR("COMPILE-ERROR", false),
    BUILD_FAIL("BUILD-FAIL", false),
    NOT_RUN("NOT-RUN", false),
    TIMEOUT_WALL("TIMEOUT-WALL", false),
    OOM("OOM", false);

    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown mutant outcome: %s");
    private final String text;
    private final boolean carriesVerdict;

    MutantOutcome(String text, boolean carriesVerdict) {
        this.text = text;
        this.carriesVerdict = carriesVerdict;
    }

    @Override
    @JsonValue
    public String text() {
        return text;
    }

    public boolean carriesVerdict() {
        return carriesVerdict;
    }

    public static Result<MutantOutcome> mutantOutcome(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
