package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;

/// The `hosts` rows a function reads.
public record Fleet(List<Host> hosts) {
    public static Fleet fleet(List<Host> hosts) {
        return new Fleet(List.copyOf(hosts));
    }

    public Option<Host> host(HostName name) {
        return Option.from(hosts.stream()
                                .filter(host -> host.name()
                                                    .equals(name))
                                .findFirst());
    }

    /// The fleet with `host`'s row in place of the row of the same name, or added after the others.
    public Fleet with(Host host) {
        return host(host.name()).isPresent()
               ? fleet(hosts.stream()
                            .map(other -> replaced(other, host))
                            .toList())
               : fleet(Stream.concat(hosts.stream(), Stream.of(host))
                             .toList());
    }

    private static Host replaced(Host other, Host host) {
        return other.name()
                    .equals(host.name())
               ? host
               : other;
    }
}
