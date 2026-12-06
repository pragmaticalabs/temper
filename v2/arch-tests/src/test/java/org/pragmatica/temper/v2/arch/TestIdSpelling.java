package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.ConstantInstruction;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;

/// The test-id spelling rule (C-V209-ACCEPT L1): a test is named `classname#name` in ONE place, `TestId` (the mutate package),
/// and the tally and mutate packages reach that spelling only through it. A top-level class in scope other than `TestId` is red when
/// it holds the `#` separator at all:
///
/// - STRING-ID: a string constant containing `#` (`className + "#" + name`, a `"#"` constant, a `split("#")`);
/// - CHAR-ID: the character `#` (`indexOf('#')`, a `charAt(i) == '#'`), which the class file keeps as the integer 35.
///
/// The test is by top-level class (a lambda and a nested record belong to it). A tripwire for the way the id was once built, not a
/// proof: a separator assembled at run time, or an id built from a constant that another class holds, is not seen. Building a
/// `TestId` from the attributes of a report (`TestId.testId(classname, name)`) is the sanctioned way and stays green.
final class TestIdSpelling {
    static final String TEST_ID = "org.pragmatica.temper.v2.agent.mutate.TestId";
    static final List<String> TALLY_AND_MUTATE = List.of("org.pragmatica.temper.v2.agent.report.", "org.pragmatica.temper.v2.agent.mutate.");
    private static final int HASH = '#';

    private TestIdSpelling() {}

    static List<String> violations(JavaClasses classes, Predicate<String> inScope) {
        return classes.stream()
                      .filter(type -> inScope.test(type.getName()) && !TEST_ID.equals(topLevel(type)))
                      .flatMap(TestIdSpelling::spellings)
                      .distinct()
                      .sorted()
                      .toList();
    }

    static boolean inTallyOrMutate(String className) {
        return TALLY_AND_MUTATE.stream().anyMatch(className::startsWith);
    }

    private static Stream<String> spellings(JavaClass type) {
        var bytes = bytes(type);
        var inStrings = !StringSites.symbols(bytes, text -> text.contains("#")).isEmpty();
        var inChars = holdsHashChar(bytes);

        return Stream.of(inStrings ? "STRING-ID " + topLevel(type) : "", inChars ? "CHAR-ID " + topLevel(type) : "")
                     .filter(text -> !text.isEmpty());
    }

    private static boolean holdsHashChar(byte[] bytes) {
        return ClassFile.of().parse(bytes).methods().stream()
                        .flatMap(method -> method.code().stream())
                        .flatMap(code -> code.elementList().stream())
                        .anyMatch(element -> element instanceof ConstantInstruction constant && constant.constantValue() instanceof Integer value && value == HASH);
    }

    private static byte[] bytes(JavaClass type) {
        var uri = type.getSource().orElseThrow(() -> new IllegalStateException("no class file for " + type.getName())).getUri();

        try (InputStream stream = uri.toURL().openStream()) {
            return stream.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String topLevel(JavaClass type) {
        return type.getName().replaceFirst("\\$.*$", "");
    }
}
