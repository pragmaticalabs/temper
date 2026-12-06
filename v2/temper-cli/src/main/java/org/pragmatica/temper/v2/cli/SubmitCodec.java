package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Result;


/// The JSON of a submit, kept out of the verbs: the adapter writes the request the controller reads and reads the answer it
/// writes (an answer this CLI cannot read is a protocol failure, 32).
public interface SubmitCodec {
    Result<String> write(SubmitRequest request);
    Result<SubmitAnswer> read(String body);
}
