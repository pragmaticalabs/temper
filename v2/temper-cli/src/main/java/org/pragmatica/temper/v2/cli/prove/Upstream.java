package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// What a selection of reactor modules still lacks: the one question the submit check asks of the reactor.
public sealed interface Upstream {
    static Result<Option<String>> missing(Map<String, String> poms,
                                          XmlReader reader,
                                          List<String> selected,
                                          List<String> installed) {
        return Refusal.usage("not implemented").result();
    }

    record unused() implements Upstream {}
}
