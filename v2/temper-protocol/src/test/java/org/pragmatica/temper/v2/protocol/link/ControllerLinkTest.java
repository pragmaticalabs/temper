package org.pragmatica.temper.v2.protocol.link;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;


/// The rules of a controller address. What the pin does on a real connection is `PinnedTlsTest` in temperd.
class ControllerLinkTest {
    private static final String PIN = "0123456789abcdef".repeat(4);

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:8443", "http://localhost:8443", "http://[::1]:8443"})
    void plainHttp_isForThisMachineOnly_andTakesNoPin(String url) {
        assertThat(answer(url, Option.none())).isEqualTo("accepted");
        assertThat(answer(url, Option.some(PIN))).isEqualTo(LinkError.PIN_WITHOUT_TLS.message());
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://10.0.0.5:8443", "http://controller.example", "http://127.evil.example", "http://localhost.evil.example"})
    void plainHttpToAnotherMachine_isRefused_withAndWithoutAPin(String url) {
        assertThat(answer(url, Option.none())).isEqualTo(LinkError.PLAIN_REMOTE.message());
        assertThat(answer(url, Option.some(PIN))).isEqualTo(LinkError.PLAIN_REMOTE.message());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://10.0.0.5:8443", "HTTPS://controller.example", "https://127.0.0.1:8443"})
    void https_needsThePin_onThisMachineToo(String url) {
        assertThat(answer(url, Option.some(PIN))).isEqualTo("accepted");
        assertThat(answer(url, Option.none())).isEqualTo(LinkError.MISSING_PIN.message());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF", "01:23:45"})
    void aPinOfAnotherShape_isRefused(String pin) {
        assertThat(answer("https://10.0.0.5", Option.some(pin))).isEqualTo(LinkError.BAD_PIN.message());
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///etc/passwd", "controller:8443", "/path", "", "http://", "not a url"})
    void anythingButHttpWithAHost_isRefused(String url) {
        assertThat(answer(url, Option.none())).isEqualTo(LinkError.NOT_HTTP.message());
    }

    @Test
    void credentialsInTheUrl_areRefused_andNotRepeated() {
        assertThat(answer("https://user:hunter2@10.0.0.5", Option.some(PIN))).isEqualTo(LinkError.CREDENTIALS_IN_URL.message())
                                                                            .doesNotContain("hunter2");
    }

    private static String answer(String url, Option<String> pin) {
        return ControllerLink.controllerLink(url, pin).fold(cause -> cause.message(), _ -> "accepted");
    }
}
