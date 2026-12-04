package org.pragmatica.temper.v2.controller;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// A build host's name, the key of a `hosts` row (§3.2) and of a ticket's pin. The design fixes no format (marked guess: 1-63
/// characters of lower-case letters, digits and `-`, not leading with `-`, the shape of a DNS label, as `cloudbb-9`).
public record HostName(String value) {
    private static final Pattern FORMAT = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    private static final Fn1<Cause, String> NOT_A_HOST_NAME = Causes.forOneValue("Not a host name: %s");

    public static Result<HostName> hostName(String raw) {
        return Verify.ensure(raw,
                             Verify.Is::present,
                             NOT_A_HOST_NAME.apply("null"))
                     .flatMap(text -> Verify.ensure(text,
                                                    Verify.Is::matches,
                                                    FORMAT,
                                                    NOT_A_HOST_NAME.apply(text)))
                     .map(HostName::new);
    }

    public String text() {
        return value;
    }

    /// The name itself, so a refusal's message reads `cloudbb-9`, not the record's component dump.
    @Override
    public String toString() {
        return value;
    }
}
