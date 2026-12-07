package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;


/// One mutant definition (C-S6-SPLIT G1): the id, the file it edits, the text it replaces (exactly once) and its replacement, and
/// the tests (`Class` or `Class#method`) whose failure is its kill. Marked guess: the wire names are `oldText`/`newText`.
public record MutantDef(String id, String file, String oldText, String newText, List<String> expect) {
    public MutantDef(String id, String file, String oldText, String newText, List<String> expect) {
        this.id = id;
        this.file = file;
        this.oldText = oldText;
        this.newText = newText;
        this.expect = List.copyOf(expect);
        Components.nonNull(this);
    }

    public static MutantDef mutantDef(String id, String file, String oldText, String newText, List<String> expect) {
        return new MutantDef(id, file, oldText, newText, expect);
    }
}
