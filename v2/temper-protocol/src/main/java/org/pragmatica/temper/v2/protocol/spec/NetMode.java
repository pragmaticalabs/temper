package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The network a job runs in (`--net host|isolated`, D1351, D1354): `host` is the default (D1366), `isolated` is the opt-in
/// container of D903.
public enum NetMode implements WireName {
    HOST("host"),
    ISOLATED("isolated");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown net mode: %s");
    private final String text;
    NetMode(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<NetMode> netMode(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
