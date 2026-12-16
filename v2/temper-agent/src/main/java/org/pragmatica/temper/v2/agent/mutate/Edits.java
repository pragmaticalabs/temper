package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The workspace edits of a mutate run (MU6): `apply` writes a mutant into its file and answers what was there; `restore` writes
/// those bytes back with a new mtime and checks their sha256, and a restore that cannot is a failure that aborts the ticket.
public interface Edits {
    Result<Original> apply(MutantDef definition);
    Result<Unit> restore(Original original);

    /// A file as it was before a mutant: its text and the sha256 of its bytes.
    record Original(String file, String text, String sha256) {
        public Original(String file, String text, String sha256) {
            this.file = file;
            this.text = text;
            this.sha256 = sha256;
            Components.nonNull(this);
        }

        public static Original original(String file, String text, String sha256) {
            return new Original(file, text, sha256);
        }
    }
}
