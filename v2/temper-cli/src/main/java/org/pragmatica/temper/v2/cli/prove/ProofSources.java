package org.pragmatica.temper.v2.cli.prove;

import org.pragmatica.lang.Result;


/// Everything `temper prove` knows about a commit, read from the repository in `directory` and computed: nothing is sent.
public interface ProofSources {
    Result<Proving> read(String directory, String base, String head);
}
