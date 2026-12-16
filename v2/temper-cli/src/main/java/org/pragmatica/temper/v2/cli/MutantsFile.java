package org.pragmatica.temper.v2.cli;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;


/// The definitions file of `temper mutate` (C-MUTATE-WIRE, C-S6-DEFS): `{"mutants": [{"id": ..., ...}]}`, read for its ids, which are the spec's `mutantIds`, and checked whole (the denominator the verdict is counted
/// against). The driver reads the definitions themselves from the prepared workspace at the submitted sha, at the fixed path [#FIXED]; `Sources.definitions` reads the working file and refuses a `--spec` that
/// is not exactly that file of `--src`, and the bundle's own clean-tree check refuses a file edited since the commit, so the bytes read here are the bytes the bundle carries.
public sealed interface MutantsFile {
    String FIXED = ".temper/mutants.json";

    /// The expected shape, as the message names it: the wire names of `MutantDef`, the record the agent reads the same file through.
    String SHAPE = "{\"mutants\": [{\"id\", \"file\", \"old_text\", \"new_text\", \"expect\": [\"Class\" or \"Class#method\"]}]}, every field present";

    /// The ids of the definitions, in file order: at least one, each without whitespace and distinct. The definitions are read whole as the agent reads them (`SubmitCodec.definitions`, `MutantDef`: every field present),
    /// so a file the driver would refuse at the unit (`REFUSED(preflight-undecided)`) is refused at submit, naming the field; each `expect` entry is a class or `Class#method`, never `Class.method`, which the driver reads
    /// as a class of that name, finds in no report and so ends the control red (#406).
    static Result<List<String>> ids(List<MutantDef> definitions) {
        var ids = definitions.stream().map(mutant -> mutant == null || mutant.id() == null
                                                     ? ""
                                                     : mutant.id()).toList();

        return ids.isEmpty()
               ? Refusal.usage("mutate: " + FIXED + " lists no mutants").result()
               : offender(ids).fold(() -> expected(definitions, ids),
                                    id -> Refusal.usage("mutate: " + FIXED
                                                       + " needs a distinct id without whitespace on every mutant, not \"" + id
                                                       + "\"").result());
    }

    private static Result<List<String>> expected(List<MutantDef> definitions, List<String> ids) {
        return Option.from(definitions.stream()
                                      .filter(Objects::nonNull)
                                      .map(MutantsFile::expectProblem)
                                      .filter(Option::isPresent)
                                      .findFirst())
                     .flatMap(problem -> problem)
                     .fold(() -> Result.success(ids),
                           problem -> Refusal.usage("mutate: " + FIXED + " " + problem).result());
    }

    /// What is wrong with a mutant's `expect`, if anything: none listed (a control that expects no class credits nothing), a blank entry, or `Class.method`.
    private static Option<String> expectProblem(MutantDef mutant) {
        return mutant.expect()
                     .isEmpty()
               ? Option.some("mutant \"" + mutant.id()
                            + "\" has an empty expect: name the test classes (`Class` or `Class#method`) whose failure kills it")
               : Option.from(mutant.expect()
                                   .stream()
                                   .filter(entry -> entry.isBlank() || methodAfterDot(entry))
                                   .findFirst()).map(entry -> "mutant \"" + mutant.id()
                                                             + "\" expects \"" + entry
                                                             + "\": use \"" + rewritten(entry)
                                                             + "\" (a `.` separates package and class only)");
    }

    /// CTO ruling (12-16, not a guess): refused, not warned. An entry with no `#` whose last dot-segment starts lower-case after a segment that starts upper-case (`FooTest.bar`) is a method spelled with a dot; `org.x.FooTest` and `FooTest$Inner` pass.
    private static boolean methodAfterDot(String entry) {
        var parts = entry.split("\\.");
        var last = parts[parts.length - 1];

        return ! entry.contains("#")
               && parts.length > 1
               && !last.isEmpty()
               && Character.isLowerCase(last.charAt(0))
               && !parts[parts.length - 2].isEmpty()
               && Character.isUpperCase(parts[parts.length - 2].charAt(0));
    }

    /// The entry with its last dot made the method separator: `Foo.bar` is `Foo#bar`.
    private static String rewritten(String entry) {
        var at = entry.lastIndexOf('.');

        return at < 0
               ? entry
               : entry.substring(0, at) + "#" + entry.substring(at + 1);
    }

    private static Option<String> offender(List<String> ids) {
        var seen = new HashSet<String>();

        return Option.from(ids.stream()
                              .filter(id -> id.isEmpty() || id.chars()
                                                              .anyMatch(Character::isWhitespace) || !seen.add(id))
                              .findFirst());
    }

    record unused() implements MutantsFile {}
}
