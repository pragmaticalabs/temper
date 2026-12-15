package org.pragmatica.temper.v2.protocol.spec;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Malformed;


/// The one rule for the modules of `--bootstrap` (#379, ruling C-379): comma-separated, relative module paths, nothing else. The pre-step is
/// `install -DskipTests -pl <modules> -am`, built by temper alone, so a module list is the only thing a user puts into it, and an entry that could be read
/// as a flag, a goal or a property (a leading `-`, a `:` or an `=`), an absolute path, a `..` segment, whitespace or an empty entry is refused by name.
/// `modules` is the CLI's reading of the flag's text; `Spec` applies `module` to every entry it carries, so the CLI and the controller refuse the same text.
public sealed interface BootstrapModules {
    String FIELD = "bootstrap";
    Pattern MODULE = Pattern.compile("^(?!.*\\.\\.)[A-Za-z0-9_][A-Za-z0-9_.-]*(/[A-Za-z0-9_][A-Za-z0-9_.-]*)*$");

    /// The entries of the flag's text, each one checked; the first bad entry is named.
    static Result<List<String>> modules(String text) {
        return Result.allOf(Arrays.stream(text.split(",", -1)).map(BootstrapModules::module).toList());
    }

    /// One entry: a relative module path of letters, digits, `_`, `.` and `-`, no segment starting with `.` or `-`, and no `..`.
    static Result<String> module(String entry) {
        return Verify.ensure(entry,
                             Verify.Is::matches,
                             MODULE,
                             Malformed.malformed(FIELD,
                                                 "module '" + entry
                                                + "' is not a relative module path (no flag, goal, property, absolute path, '..', whitespace or empty entry)"));
    }

    record unused() implements BootstrapModules {}
}
