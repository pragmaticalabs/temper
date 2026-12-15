package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Result;


/// Where the code of a `build` or `exec` comes from (D:1119-1121, TK2): the commit at `HEAD` of a working directory, as a git
/// bundle of `<base>..HEAD`. The adapter runs git; the verbs never do. A failure is a `Refusal` naming what git said.
public interface Sources {
    /// The bundle of `<base>..HEAD` of the repository at `directory`, with the full sha of its `HEAD`.
    Result<Bundle> bundle(String directory, String base);

    /// The text of the definitions file `spec` of the working directory `directory` (`temper mutate`): `spec` must be `.temper/mutants.json` of `directory`, the one path the driver reads from the prepared workspace
    /// (C-S6-DEFS). A source that reads no files refuses; the adapter that reads the working directory overrides this.
    default Result<String> definitions(String directory, String spec) {
        return Refusal.usage("mutate: this source reads no definitions file").result();
    }

    /// The text of the file `path` (relative to the checkout) of the working directory `directory`, read for the `-pl` check (#372). The tree is proven clean by `bundle`, so the disk is the committed `HEAD`. A source that reads no files refuses; the check then says it could not be made.
    default Result<String> file(String directory, String path) {
        return Refusal.usage("this source reads no files").result();
    }

    /// The commit the bundle ends on and the bundle's bytes.
    record Bundle(String head, byte[] content) {
        public static Bundle bundle(String head, byte[] content) {
            return new Bundle(head, content);
        }
    }
}
