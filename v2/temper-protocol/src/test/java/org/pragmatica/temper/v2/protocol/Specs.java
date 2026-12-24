package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

/// Test fixture: one spec of each shape the findings rule tells apart (C-SEAL-FINDINGS-A): whether its arguments run the tests, and its kind.
final class Specs {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private Specs() {}

    /// A build that runs the test phase (`verify`): reports are written.
    static Spec buildVerify() {
        return of(JobKind.BUILD, List.of("verify"), List.of());
    }

    /// A build that names the surefire goal alone: reports are written.
    static Spec buildSurefireGoal() {
        return of(JobKind.BUILD, List.of("surefire:test"), List.of());
    }

    /// A build that stops before the test phase: no report is written.
    static Spec buildCompile() {
        return of(JobKind.BUILD, List.of("compile"), List.of());
    }

    /// An exec unit that runs no test goal.
    static Spec execCompile() {
        return of(JobKind.EXEC, List.of("compile"), List.of());
    }

    /// An exec unit that does run a test phase: its arguments say so, and the kind does not excuse it.
    static Spec execVerify() {
        return of(JobKind.EXEC, List.of("verify"), List.of());
    }

    static Spec mutate() {
        return of(JobKind.MUTATE, List.of("compile"), List.of("m1"));
    }

    static Spec script() {
        return Spec.spec("pragmaticalabs/temper", SHA, JobKind.SCRIPT, List.of("ops/check.sh"), List.of(), List.of(), Option.some(4), 1, false, List.of(), false, NetMode.HOST, Option.some(600)).unwrap();
    }

    private static Spec of(JobKind kind, List<String> args, List<String> mutantIds) {
        return Spec.spec("pragmaticalabs/temper", SHA, kind, args, List.of(), List.of(), Option.none(), 1, false, mutantIds, false, NetMode.HOST, Option.none()).unwrap();
    }
}
