package org.pragmatica.temper.v2.agent.mutate;

import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One spelling of a test, for both sides of a kill: a mutant definition's `expect` entry and a failing testcase of the
/// mutant's own run. It is the canonical id S4's tally writes, `classname#name` with both attributes exactly as the surefire XML
/// spells them (feat/v2-s4, `report/ReportScan.java:87`), so `$Nested` stays in the class and a parameterised `m(int)[2]` stays
/// in the method. An entry, class-level or method-level, covers its class and the classes nested in it (`X$...`, never a longer name
/// that merely starts the same way: `Outer` is followed by the end or by `$`); a method-level entry covers that method in them.
/// A bare `m` (no parameter list, no index) covers every invocation and overload of `m` in a failure: `m`, `m(Path)`, `m(String, String)[3]` (surefire spells an injected or parameterised method so; C-449-1). A spelled
/// `m(Path)` or `m(Path)[2]` stays exact. The class part is read the same way in both.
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
        return coversClass(failure.className) && method.fold(() -> true, name -> coversMethod(name, failure));
    }

    /// Whether this entry is a method entry in the class of `failure` that does not cover it: the failure reads as a near miss of
    /// the entry ("expected C#m(Path); failed C#m(String)").
    public boolean nearlyCovers(TestId failure) {
        return method.fold(() -> false, _ -> coversClass(failure.className) && !covers(failure));
    }

    /// The entry's spelling is a prefix of the reported one: it is the reported method itself, or it with an invocation index `[n]`
    /// after it; a bare entry (no parameter list, no index) also takes a parameter list `(...)` after it. Prefix tests only: the
    /// strip needs no search of the reported text (the `HostReadGateTest` ban on hand parsing).
    private static boolean coversMethod(String name, TestId failure) {
        return failure.method.fold(() -> false,
                                   reported -> reported.equals(name) || reported.startsWith(name + "[") || isBare(name) && reported.startsWith(name
                                                                                                                                              + "("));
    }

    /// A method spelled without a parameter list or an invocation index; read by character stream, as `parse` reads.
    private static boolean isBare(String name) {
        return taken(name.chars().takeWhile(character -> character != '(' && character != '[')).length() == name.length();
    }

    /// Whether this entry names the class the report calls `reported`, or a class nested in it (C-457-2: the one predicate of the control
    /// credit and the mutant credit and kill). A simple name matches its qualified spelling, never a longer simple name that merely
    /// ends the same way.
    public boolean coversClass(String reported) {
        return enclosing(reported).anyMatch(this::sameClass);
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
