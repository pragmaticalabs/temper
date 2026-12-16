package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;


/// One mutant definition (C-S6-SPLIT G1): the id, the file it edits, the text it replaces (exactly once) and its replacement, and
/// the tests (`Class` or `Class#method`) whose failure is its kill. The wire names are the protocol mapper's snake_case, `{id, file, old_text, new_text, expect}`; the CLI (`MutantsFile`, at submit) and the agent (`WorkspaceMutants`, at the unit) both read a definition through this record, so a file one accepts the other reads (#406).
public record MutantDef(String id, String file, String oldText, String newText, List<String> expect) {
    public MutantDef(String id, String file, String oldText, String newText, List<String> expect) {
        this.id = id;
        this.file = file;
        this.oldText = oldText;
        this.newText = newText;
        this.expect = expect == null
                      ? null
                      : List.copyOf(expect);  // a missing `expect` stays null for `Components.nonNull` to name, never an NPE of its own
        Components.nonNull(this);
    }

    public static MutantDef mutantDef(String id, String file, String oldText, String newText, List<String> expect) {
        return new MutantDef(id, file, oldText, newText, expect);
    }
}
