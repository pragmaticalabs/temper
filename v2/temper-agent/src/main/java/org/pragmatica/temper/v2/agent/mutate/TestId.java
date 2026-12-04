package org.pragmatica.temper.v2.agent.mutate;

import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One spelling of a test, for both sides of a kill: a mutant definition's `expect` entry and a failing testcase of the
/// mutant's own run. It is the canonical id S4's tally writes, `classname#name` with both attributes exactly as the surefire XML
/// spells them (feat/v2-s4, `report/ReportScan.java:87`), so `$Nested` stays in the class and a parameterised `m(int)[2]` stays
/// in the method. A class-level entry (no `#`) covers its class and the classes nested in it (`X$...`); a method-level entry
/// covers exactly that class and that method name. A bare `m` covers no `m(int)[2]`: the definition spells what the XML spells.
public record TestId(String className, Option<String> method) {
    public TestId(String className, Option<String> method) {
        this.className = className;
        this.method = method;
        Components.nonNull(this);
    }

    public static TestId testId(String className, Option<String> method) {
        return new TestId(className, method);
    }

    /// Splits at the first `#`; text without one is a class.
    public static TestId parse(String text) {
        var at = text.indexOf('#');

        return at < 0
               ? testId(text, Option.none())
               : testId(text.substring(0, at),
                        Option.some(text.substring(at + 1)));
    }

    /// Whether this entry names the failing testcase `failure`.
    public boolean covers(TestId failure) {
        return coversClass(failure.className) && method.fold(() -> true,
                                                             name -> failure.method.fold(() -> false, name::equals));
    }

    /// Whether this entry names the class the report calls `reported` (a simple name matches its qualified spelling, never a
    /// longer simple name that merely ends the same way).
    public boolean coversClass(String reported) {
        return method.fold(() -> enclosing(reported).anyMatch(this::sameClass), _ -> sameClass(reported));
    }

    private boolean sameClass(String reported) {
        return reported.equals(className) || reported.endsWith("." + className);
    }

    /// The reported class and each class that encloses it, cut at every `$`.
    private static Stream<String> enclosing(String reported) {
        return Stream.concat(Stream.of(reported),
                             IntStream.range(0,
                                             reported.length())
                                      .filter(at -> reported.charAt(at) == '$')
                                      .mapToObj(at -> reported.substring(0, at)));
    }
}
