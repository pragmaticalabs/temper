package org.pragmatica.temper.v2.cli.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.SubmitAnswer;
import org.pragmatica.temper.v2.cli.SubmitCodec;
import org.pragmatica.temper.v2.cli.SubmitRequest;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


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
    };

    record unused() implements ProtocolSubmitCodec {}
}
