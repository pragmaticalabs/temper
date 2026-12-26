package org.pragmatica.temper.v2.cli;

import java.util.List;

import org.pragmatica.temper.v2.cli.prove.GroupRun;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;


/// The JSON of a submit, kept out of the verbs: the adapter writes the request the controller reads and reads the answer it
/// writes (an answer this CLI cannot read is a protocol failure, 32).
public interface SubmitCodec {
    Result<String> write(SubmitRequest request);
    Result<SubmitAnswer> read(String body);
    /// The definitions of a mutate's file, read through the record the agent reads them with (`MutantDef`): a file the agent could not read is a usage refusal here (#406).
    Result<List<MutantDef>> definitions(String text);
    /// The one-line form of a served ticket body (`show --brief`): a body this CLI cannot read is a protocol failure, 32.
    Result<String> brief(String body);
    /// The archive pointer of a served ticket body (`reports`): a body this CLI cannot read is a protocol failure, 32.
    Result<ServedArchive> archive(String body);
    /// The default `queue` listing from the live rows served and the sealed and ingested rows served: every live row, the newest `keep` of the others (#504); a body that is not a JSON array is a protocol failure, 32.
    Result<Bounded> bounded(List<String> live, List<String> sealed, int keep);
    /// The runs of a commit's lane for `prove --check` (#553), in the order served; a row that cannot be understood is kept as unreadable, and a body that is not a JSON array is a protocol failure, 32.
    Result<List<GroupRun>> group(String body);
}
