package org.pragmatica.temper.v2.cli;

import java.util.HashSet;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// The definitions file of `temper mutate` (C-MUTATE-WIRE, C-S6-DEFS): `{"mutants": [{"id": ..., ...}]}`, read for its ids, which are the spec's `mutantIds` (the denominator the verdict is counted
/// against). The driver reads the definitions themselves from the prepared workspace at the submitted sha, at the fixed path [#FIXED]; `Sources.definitions` reads the working file and refuses a `--spec` that
/// is not exactly that file of `--src`, and the bundle's own clean-tree check refuses a file edited since the commit, so the bytes read here are the bytes the bundle carries.
public sealed interface MutantsFile {
    String FIXED = ".temper/mutants.json";

    /// The ids of the definitions text, in file order: at least one, each without whitespace and distinct.
    static Result<List<String>> ids(String text) {
        return ProtocolJson.mapper()
                           .readString(text, Definitions.class)
                           .mapError(cause -> Refusal.usage("mutate: " + FIXED
                                                           + " is not {\"mutants\": [{\"id\": ...}]}: " + cause.message()))
                           .flatMap(MutantsFile::usable);
    }

    private static Result<List<String>> usable(Definitions definitions) {
        var ids = definitions.mutants()
                             .stream()
                             .map(mutant -> mutant == null || mutant.id() == null
                                            ? ""
                                            : mutant.id())
                             .toList();

        return ids.isEmpty()
               ? Refusal.usage("mutate: " + FIXED + " lists no mutants").result()
               : offender(ids).fold(() -> Result.success(ids),
                                    id -> Refusal.usage("mutate: " + FIXED
                                                       + " needs a distinct id without whitespace on every mutant, not \"" + id
                                                       + "\"").result());
    }

    private static Option<String> offender(List<String> ids) {
        var seen = new HashSet<String>();

        return Option.from(ids.stream()
                              .filter(id -> id.isEmpty() || id.chars()
                                                              .anyMatch(Character::isWhitespace) || !seen.add(id))
                              .findFirst());
    }

    /// The file's shape for what the CLI reads: the ids; every other field is the driver's.
    record Definitions(List<Mutant> mutants) {
        public Definitions(List<Mutant> mutants) {
            this.mutants = mutants == null
                           ? List.of()
                           : mutants;
        }
    }

    record Mutant(String id) {}

    record unused() implements MutantsFile {}
}
