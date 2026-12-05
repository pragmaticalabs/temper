package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Result;


/// Where the code of a `build` or `exec` comes from (D:1119-1121, TK2): the commit at `HEAD` of a working directory, as a git
/// bundle of `<base>..HEAD`. The adapter runs git; the verbs never do. A failure is a `Refusal` naming what git said.
public interface Sources {
    /// The bundle of `<base>..HEAD` of the repository at `directory`, with the full sha of its `HEAD`.
    Result<Bundle> bundle(String directory, String base);

    /// The commit the bundle ends on and the bundle's bytes.
    record Bundle(String head, byte[] content) {
        public static Bundle bundle(String head, byte[] content) {
            return new Bundle(head, content);
        }
    }
}
