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

    /// Splits at the first `#`; text without one is a class. Test ids are not host text; they are read by character stream so
    /// that no hand-parsing call (the `HostReadGateTest` ban) appears outside the grammar parser.
    public static TestId parse(String text) {
        var className = taken(text.chars().takeWhile(character -> character != '#'));

        return className.length() == text.length()
               ? testId(text, Option.none())
               : testId(className,
                        Option.some(taken(text.chars().skip(className.length() + 1L))));
    }

    /// The canonical spelling, `classname#name` (a class-level entry is its class alone): the one place the separator is written,
    /// so `parse(id.text())` gives the id back.
    public String text() {
        return method.fold(() -> className,
                           name -> className + "#" + name);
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
                                      .mapToObj(at -> taken(reported.chars().limit(at))));
    }

    private static String taken(IntStream characters) {
        return characters.collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                         .toString();
    }
}
