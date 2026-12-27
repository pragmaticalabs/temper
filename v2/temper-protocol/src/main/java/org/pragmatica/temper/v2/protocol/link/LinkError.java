package org.pragmatica.temper.v2.protocol.link;

import org.pragmatica.lang.Cause;


/// Why a controller address is not used. No message holds the address: it can carry credentials.
public enum LinkError implements Cause {
    NOT_HTTP("The controller URL must be an absolute http or https URL with a host"),
    CREDENTIALS_IN_URL("The controller URL must not carry credentials"),
    PLAIN_REMOTE("The controller is not on this host: its URL must be https, the key may not cross a network in the clear"),
    MISSING_PIN("An https controller needs the pin, the SHA-256 of its certificate"),
    PIN_WITHOUT_TLS("A pin is given but the controller URL is http: use https, or drop the pin"),
    BAD_PIN("The pin must be the SHA-256 of the controller's certificate, 64 lowercase hex digits");
    private final String message;
    LinkError(String message) {
        this.message = message;
    }
    @Override
    public String message() {
        return message;
    }
}
