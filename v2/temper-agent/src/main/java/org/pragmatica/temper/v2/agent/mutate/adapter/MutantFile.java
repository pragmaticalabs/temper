package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.MutantDef;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// The `mutants.json` of a mutate unit (C-S6-SPLIT G1), read for the driver: its sha256 must be the one submitted, checked before any
/// definition is read, let alone applied, so the unit applies exactly the definitions submitted. The protocol half (the Spec field and
/// the controller's recorded sha256) is not on main: the expected sha256 is given to the unit as a plain input.
public sealed interface MutantFile {
    JsonMapper MAPPER = ProtocolJson.mapper();

    Fn1<Cause, String> CHANGED = Causes.forOneValue("mutants.json is not the file that was submitted: sha256 %s");

    static Result<List<MutantDef>> read(String json, String expectedSha256) {
        return sha256(json).flatMap(actual -> Verify.ensure(actual,
                                                            expectedSha256::equals,
                                                            hash -> CHANGED.apply(hash + " is not " + expectedSha256)))
                     .flatMap(_ -> MAPPER.readString(json, Document.class))
                     .map(Document::mutants)
                     .map(list -> list.stream()
                                      .map(Wire::definition)
                                      .toList());
    }

    private static Result<String> sha256(String text) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<String>)() -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))));
    }

    /// The file's shape: `{"mutants": [{id, file, oldText, newText, expect}]}`.
    record Document(List<Wire> mutants) {
        public Document(List<Wire> mutants) {
            this.mutants = List.copyOf(mutants);
            Components.nonNull(this);
        }
    }

    record Wire(String id, String file, String oldText, String newText, List<String> expect) {
        public Wire(String id, String file, String oldText, String newText, List<String> expect) {
            this.id = id;
            this.file = file;
            this.oldText = oldText;
            this.newText = newText;
            this.expect = List.copyOf(expect);
            Components.nonNull(this);
        }

        MutantDef definition() {
            return MutantDef.mutantDef(id, file, oldText, newText, expect);
        }
    }

    record unused() implements MutantFile {}
}
