package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;

import org.pragmatica.temper.v2.cli.prove.GroupRun;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Bounded;
import org.pragmatica.temper.v2.cli.MutantsFile;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.ServedArchive;
import org.pragmatica.temper.v2.cli.SubmitAnswer;
import org.pragmatica.temper.v2.cli.SubmitCodec;
import org.pragmatica.temper.v2.cli.SubmitRequest;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;


/// The submit's JSON through the protocol's one mapper, as every other body of the CLI.
public sealed interface ProtocolSubmitCodec {
    SubmitCodec PROTOCOL = new SubmitCodec() {
        @Override
        public Result<String> write(SubmitRequest request) {
            return ProtocolJson.mapper().writeAsString(request);
        }

        @Override
        public Result<SubmitAnswer> read(String body) {
            return ProtocolJson.mapper()
                               .readString(body, SubmitAnswer.class)
                               .mapError(cause -> ReadFailure.Protocol.protocol("submit answer",
                                                                                cause.message()));
        }

        @Override
        public Result<List<MutantDef>> definitions(String text) {
            return ProtocolJson.mapper()
                               .readString(text, Document.class)
                               .map(Document::mutants)
                               .mapError(cause -> Refusal.usage("mutate: " + MutantsFile.FIXED
                                                               + " is not " + MutantsFile.SHAPE
                                                               + ": " + cause.message()));
        }

        @Override
        public Result<String> brief(String body) {
            return BriefLine.brief(body);
        }

        @Override
        public Result<ServedArchive> archive(String body) {
            return ServedArchiveRead.servedArchive(body);
        }

        @Override
        public Result<Bounded> bounded(List<String> live, List<String> sealed, int keep) {
            return QueueBound.bounded(live, sealed, keep);
        }

        @Override
        public Result<List<GroupRun>> group(String body) {
            return GroupServedRead.group(body);
        }
    };

    /// The file's shape: `{"mutants": [...]}`; no `mutants` is none listed.
    record Document(List<MutantDef> mutants) {
        public Document(List<MutantDef> mutants) {
            this.mutants = mutants == null
                           ? List.of()
                           : mutants;
        }
    }

    record unused() implements ProtocolSubmitCodec {}
}
