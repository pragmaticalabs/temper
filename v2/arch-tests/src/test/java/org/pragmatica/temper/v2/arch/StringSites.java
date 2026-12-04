package org.pragmatica.temper.v2.arch;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.constantpool.LoadableConstantEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/// Where a class file names a string. ArchUnit's model has no string constants, so the gate reads the class file itself
/// (java.lang.classfile). A site is the symbol that holds the literal:
/// - a constant field (`static final String X = "..."`): the field name;
/// - a method that loads it (`ldc`), or passes it as a bootstrap argument of a string concatenation (`"terms/" + host`): the
///   method name (a lambda body is `lambda$<method>$<n>`);
/// - a string constant the class declares but no field or method holds: `<class>`.
///
/// Not seen, by construction: a name assembled at run time or from separate literals, and a string in an annotation value
/// (a Utf8 constant, not a String constant). The gate is a tripwire for accidents, not a proof of absence (r4 §0).
final class StringSites {
    static final String CLASS_LEVEL = "<class>";

    private StringSites() {}

    static Set<String> symbols(byte[] classFile, Predicate<String> naming) {
        ClassModel model = ClassFile.of().parse(classFile);
        var symbols = new TreeSet<String>();

        model.fields().forEach(field -> field.findAttribute(Attributes.constantValue())
                                             .filter(value -> value.constant() instanceof StringEntry text && naming.test(text.stringValue()))
                                             .ifPresent(_ -> symbols.add(field.fieldName().stringValue())));
        model.methods().forEach(method -> method.code().ifPresent(code -> {
            if (code.elementList().stream().anyMatch(element -> loadsNamed(element, naming))) {
                symbols.add(method.methodName().stringValue());
            }
        }));
        if (symbols.isEmpty() && declaresNamed(model, naming)) {
            symbols.add(CLASS_LEVEL);
        }
        return symbols;
    }

    /// How many instructions of `method` load a string for which `naming` is true; 0 when the method is absent. Unlike
    /// `symbols`, which collapses a method to one site, this counts each use, so a second use in the same method is visible.
    static long loads(byte[] classFile, String method, Predicate<String> naming) {
        return ClassFile.of().parse(classFile).methods().stream()
                        .filter(candidate -> candidate.methodName().stringValue().equals(method))
                        .flatMap(candidate -> candidate.code().stream())
                        .flatMap(code -> code.elementList().stream())
                        .filter(element -> loadsNamed(element, naming))
                        .count();
    }

    private static boolean loadsNamed(CodeElement element, Predicate<String> naming) {
        return switch (element) {
            case ConstantInstruction.LoadConstantInstruction load -> isNamed(load.constantEntry(), naming);
            case InvokeDynamicInstruction dynamic -> dynamic.invokedynamic().bootstrap().arguments().stream().anyMatch(argument -> isNamed(argument, naming));
            default -> false;
        };
    }

    private static boolean declaresNamed(ClassModel model, Predicate<String> naming) {
        for (var entry : model.constantPool()) {
            if (entry instanceof StringEntry text && naming.test(text.stringValue())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNamed(LoadableConstantEntry entry, Predicate<String> naming) {
        return entry instanceof StringEntry text && naming.test(text.stringValue());
    }
}
