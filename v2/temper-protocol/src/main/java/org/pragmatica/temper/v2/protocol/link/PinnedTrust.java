package org.pragmatica.temper.v2.protocol.link;

import java.net.Socket;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;


/// Trusts the server that proves it holds the pinned certificate, and no other. The pin is the whole identity: the certificate's name, dates
/// and issuer are not looked at, so a controller needs no domain name and no certificate authority, and a new certificate needs a new pin.
/// The EXTENDED type matters: for a plain `X509TrustManager` the JDK adds its own check of the certificate's name.
/// The JDK fixes the shape: `void` methods that refuse by throwing, over arrays that may be null.
@SuppressWarnings({"JBCT-EX-01", "JBCT-RET-01", "JBCT-RET-06"})
final class PinnedTrust extends X509ExtendedTrustManager {
    private final CertificatePin pin;

    PinnedTrust(CertificatePin pin) {
        this.pin = pin;
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        if (chain == null || chain.length == 0 || !pin.matches(chain[0])) {
            throw new CertificateException("the controller's certificate is not the pinned one");
        }
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
        checkServerTrusted(chain, authType);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
        checkServerTrusted(chain, authType);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        throw new CertificateException("this side is a client only");
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
        checkClientTrusted(chain, authType);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
        checkClientTrusted(chain, authType);
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return new X509Certificate[0];
    }
}
