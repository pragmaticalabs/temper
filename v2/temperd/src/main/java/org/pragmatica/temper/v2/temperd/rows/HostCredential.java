package org.pragmatica.temper.v2.temperd.rows;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.HostName;


/// A builder's key or one-time enrolment code as it is presented, `<host>.<64 hex digits>`, reduced to what may be kept: the host it
/// names and the SHA-256 of the whole text. The text itself is a secret and is never a component, so no log line of this record shows
/// it. A host name has no dot, so the split is unambiguous. Parsing proves the shape only; [HostKeys] knows whether it is valid.
public record HostCredential(HostName host, String sha256) {
    private static final Pattern FORMAT = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}\\.[0-9a-f]{64}$");
    private static final Cause NOT_A_CREDENTIAL = Causes.cause("Not a builder key or code");
    private static final int SECRET_BYTES = 32;

    /// The refusal never quotes the text: it can be a mistyped secret.
    public static Result<HostCredential> hostCredential(String raw) {
        return Verify.ensure(raw, Verify.Is::present, NOT_A_CREDENTIAL)
                     .flatMap(text -> Verify.ensure(text, Verify.Is::matches, FORMAT, NOT_A_CREDENTIAL))
                     .flatMap(text -> Result.all(HostName.hostName(text.substring(0,
                                                                                  text.indexOf('.'))),
                                                 Sha256.hex(text.getBytes(StandardCharsets.UTF_8)))
                                            .map(HostCredential::new));
    }

    /// A new secret for `host`, as text: the one time it exists in the controller.
    public static String minted(HostName host) {
        var secret = new byte[SECRET_BYTES];

        new SecureRandom().nextBytes(secret);

        return host.text() + "." + HexFormat.of().formatHex(secret);
    }
}
