package org.pragmatica.temper.v2.cli.prove;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The text of `prove.json`, none when the branch point has no such file, as a checked value or a refusal naming the field.
public interface ProveFileReader {
    Result<ProveFile> read(Option<String> text);
}
