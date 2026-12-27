package org.pragmatica.temper.v2.cli.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Builders;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;


/// The builder verbs' controller: the address of the controller file and the client that asks there.
record ControllerBuilders(ControllerLink link, ControllerClient client) implements Builders {
    static ControllerBuilders controllerBuilders(ControllerLink link, ControllerClient client) {
        return new ControllerBuilders(link, client);
    }

    @Override
    public Result<String> address() {
        return link.pin()
                   .filter(_ -> !onlyHere(link.url().getHost()))
                   .map(pin -> link.url() + " " + pin.sha256())
                   .toResult(Refusal.usage("builder add: the controller file names " + link.url()
                                          + ", which only this machine reaches; a builder needs the https address and its pin"));
    }

    /// A pinned https address can be this machine's own too (a tunnel's end): a new server would knock at itself there.
    private static boolean onlyHere(String host) {
        return "localhost".equalsIgnoreCase(host) || "[::1]".equals(host) || host.startsWith("127.");
    }

    @Override
    public Result<String> enrolCode(String builder, String cause) {
        return client.hostAct(builder, "enrol-code", cause);
    }

    @Override
    public Result<String> undrain(String builder, String cause) {
        return client.hostAct(builder, "undrain", cause);
    }
}
