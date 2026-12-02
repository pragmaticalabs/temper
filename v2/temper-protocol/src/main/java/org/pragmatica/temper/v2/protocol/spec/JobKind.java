package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import com.fasterxml.jackson.annotation.JsonValue;

/// What a ticket runs (§2, term 2): `build` (Maven args plus a selection), `mutate` (a spec) or `exec` (argv).
public enum JobKind implements WireName {
    BUILD("build"),
    MUTATE("mutate"),
    EXEC("exec");

    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown job kind: %s");
    private final String text;

    JobKind(String text) {
        this.text = text;
    }

    @Override
    @JsonValue
    public String text() {
        return text;
    }

    public static Result<JobKind> jobKind(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
