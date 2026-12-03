package org.pragmatica.temper.v2.protocol.admin;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The required `cause` of an admin-role call (§3.2, A1 L5): `ours`, `product` or `service`.
public enum AdminCause implements WireName {
    OURS("ours"),
    PRODUCT("product"),
    SERVICE("service");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("An admin call needs a cause of ours, product or service, not: %s");
    private final String text;
    AdminCause(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<AdminCause> adminCause(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
