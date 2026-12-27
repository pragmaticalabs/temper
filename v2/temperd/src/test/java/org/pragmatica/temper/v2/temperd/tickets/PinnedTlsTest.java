package org.pragmatica.temper.v2.temperd.tickets;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;

import javax.net.ssl.SSLException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


/// The controller over TLS with a certificate it made itself, reached by the link the builder and the CLI use: the pin alone decides. The
/// certificate names `controller.invalid` and no authority signed it, while the client connects to `127.0.0.1`.
class PinnedTlsTest {
    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    Path directory;

    @TempDir
    Path keys;

    @Test
    void thePinnedCertificate_isAccepted_andAnyOtherEndsTheConnectionBeforeTheKeyIsSent() throws Exception {
        var pin = certificate();

        try (var temperd = TemperdHarness.launch(directory,
                                                 "tls_certificate = \"" + keys.resolve("cert.pem") + "\"\ntls_key = \"" + keys.resolve("key.pem") + "\"")) {
            assertThat(tickets(temperd, pin).statusCode()).isEqualTo(200);
            assertThatThrownBy(() -> tickets(temperd, "0".repeat(64))).isInstanceOf(SSLException.class).hasMessageContaining("not the pinned one");
        }
    }

    private static HttpResponse<String> tickets(TemperdHarness temperd, String pin) throws Exception {
        var link = ControllerLink.controllerLink("https://127.0.0.1:" + temperd.port(), Option.some(pin)).unwrap();

        try (var client = link.client(Duration.ofSeconds(10))) {
            return client.send(HttpRequest.newBuilder(URI.create(link.url() + "/api/v1/tickets")).header("X-API-Key", TemperdHarness.SUBMIT_KEY).GET().build(),
                               HttpResponse.BodyHandlers.ofString());
        }
    }

    /// Writes `cert.pem` and `key.pem`, made with the JDK's keytool; the answer is the pin.
    private String certificate() throws Exception {
        var store = keys.resolve("store.p12");
        var made = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                                      "-genkeypair", "-alias", "c", "-keyalg", "EC", "-dname", "CN=controller.invalid", "-validity", "2",
                                      "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", new String(PASSWORD))
            .redirectErrorStream(true)
            .start();
        var output = new String(made.getInputStream().readAllBytes());

        assertThat(made.waitFor()).as(output).isZero();

        var opened = KeyStore.getInstance(store.toFile(), PASSWORD);
        var certificate = opened.getCertificate("c").getEncoded();

        Files.writeString(keys.resolve("cert.pem"), pem("CERTIFICATE", certificate));
        Files.writeString(keys.resolve("key.pem"), pem("PRIVATE KEY", opened.getKey("c", PASSWORD).getEncoded()));

        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate));
    }

    private static String pem(String kind, byte[] der) {
        return "-----BEGIN " + kind + "-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(der) + "\n-----END " + kind + "-----\n";
    }
}
