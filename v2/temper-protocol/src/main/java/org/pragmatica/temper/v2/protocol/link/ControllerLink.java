package org.pragmatica.temper.v2.protocol.link;

import java.net.URI;
import java.net.http.HttpClient;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Set;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.check.Components;


/// How the builder and the CLI reach the controller. Plain http only on the same machine; https always with the pin of the controller's
/// certificate, on the same machine too, so there is one meaning of https and a key is never sent to a server that is not the pinned one.
public record ControllerLink(URI url, Option<CertificatePin> pin) {
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "[::1]");

    public ControllerLink(URI url, Option<CertificatePin> pin) {
        this.url = url;
        this.pin = pin;
        Components.nonNull(this);
    }

    public static Result<ControllerLink> controllerLink(String url, Option<String> pin) {
        return location(url).flatMap(address -> pinned(pin).flatMap(certificate -> allowed(address, certificate)));
    }

    /// A client for this link. It follows no redirect (the JDK's default) and uses no proxy, whatever the JVM's settings say, so the key goes to
    /// this address only.
    public HttpClient client(Duration connectTimeout) {
        var builder = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(connectTimeout);

        return pin.map(certificate -> context(certificate))
                  .fold(() -> builder,
                        builder::sslContext)
                  .build();
    }

    private static Result<ControllerLink> allowed(URI url, Option<CertificatePin> pin) {
        if (isHttps(url)) {
            return pin.isPresent()
                   ? Result.success(new ControllerLink(url, pin))
                   : LinkError.MISSING_PIN.result();
        }

        if (!LOOPBACK.contains(url.getHost())) {
            return LinkError.PLAIN_REMOTE.result();
        }

        return pin.isPresent()
               ? LinkError.PIN_WITHOUT_TLS.result()
               : Result.success(new ControllerLink(url, pin));
    }

    private static Result<URI> location(String raw) {
        return Result.lift(_ -> LinkError.NOT_HTTP,
                           () -> URI.create(raw))
                     .flatMap(url -> Verify.ensure(url, ControllerLink::isHttpWithHost, LinkError.NOT_HTTP))
                     .flatMap(url -> Verify.ensure(url, ControllerLink::hasNoCredentials, LinkError.CREDENTIALS_IN_URL));
    }

    private static Result<Option<CertificatePin>> pinned(Option<String> pin) {
        return pin.fold(() -> Result.success(Option.none()),
                        text -> CertificatePin.certificatePin(text).map(Option::some));
    }

    /// `TLSv1.3` is a protocol every Java 25 platform has, so a failure here is a broken runtime and not an answer to handle.
    @SuppressWarnings("JBCT-EX-01")
    private static SSLContext context(CertificatePin pin) {
        try {
            var context = SSLContext.getInstance("TLSv1.3");

            context.init(null, new TrustManager[]{new PinnedTrust(pin)}, null);

            return context;
        } catch (GeneralSecurityException broken) {
            throw new IllegalStateException("this Java runtime has no TLS 1.3", broken);
        }
    }

    private static boolean isHttpWithHost(URI url) {
        return Option.option(url.getHost()).isPresent() && (isHttps(url) || "http".equalsIgnoreCase(url.getScheme()));
    }

    private static boolean isHttps(URI url) {
        return "https".equalsIgnoreCase(url.getScheme());
    }

    private static boolean hasNoCredentials(URI url) {
        return Option.option(url.getUserInfo()).isEmpty();
    }
}
