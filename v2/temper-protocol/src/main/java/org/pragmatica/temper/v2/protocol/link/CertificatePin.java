package org.pragmatica.temper.v2.protocol.link;

import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.HexFormat;
import java.util.regex.Pattern;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The SHA-256 of the controller's certificate (its DER bytes), 64 lowercase hex digits: the one certificate a client accepts.
public record CertificatePin(String sha256) {
    private static final Pattern FORM = Pattern.compile("^[0-9a-f]{64}$");

    public CertificatePin(String sha256) {
        this.sha256 = sha256;
        Components.nonNull(this);
    }

    public static Result<CertificatePin> certificatePin(String raw) {
        return Verify.ensure(raw,
                             text -> FORM.matcher(text).matches(),
                             LinkError.BAD_PIN)
                     .map(CertificatePin::new);
    }

    /// Any failure to read or hash the certificate is no match.
    boolean matches(X509Certificate certificate) {
        return Result.lift(_ -> LinkError.BAD_PIN,
                           () -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())))
                     .fold(_ -> false, sha256::equals);
    }
}
