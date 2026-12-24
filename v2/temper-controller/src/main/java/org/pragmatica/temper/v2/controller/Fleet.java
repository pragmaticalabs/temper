package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// The `hosts` rows a function reads.
public record Fleet(List<Host> hosts) {
    public static Fleet fleet(List<Host> hosts) {
        return new Fleet(List.copyOf(hosts));
    }

    public Option<Host> host(HostName name) {
        return Option.from(hosts.stream().filter(host -> host.name()
                                                             .equals(name)).findFirst());
    }

    /// The fleet with `host`'s row in place of the row of the same name, or added after the others.
    public Fleet with(Host host) {
        return host(host.name()).isPresent()
               ? fleet(hosts.stream().map(other -> replaced(other, host)).toList())
               : fleet(Stream.concat(hosts.stream(), Stream.of(host)).toList());
    }

    /// True when every host that is not RETIRED reports its mirrors and none holds `repository` (#565). A drained or silent host counts with its last list; with no
    /// such host at all, or one that reports no list, nothing is known to lack it.
    public boolean lacks(String repository) {
        var counted = notRetired().toList();

        return ! counted.isEmpty() && counted.stream()
                                             .noneMatch(host -> host.holds(repository));
    }

    /// The repositories the hosts that are not RETIRED report, sorted, each once without case.
    public List<String> mirrored() {
        return notRetired().flatMap(host -> host.report()
                                                .flatMap(Report::mirrors)
                                                .stream())
                         .flatMap(List::stream)
                         .sorted()
                         .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)))
                         .stream()
                         .toList();
    }

    /// `spec` with its repository spelled as the mirrors spell it, as typed when no reported mirror is of it. Two spellings of one repository give one spec, so one
    /// dedup key.
    public Spec spelled(Spec spec) {
        return Option.from(mirrored().stream().filter(spec.repo()::equalsIgnoreCase).findFirst())
                     .map(spec::withRepo)
                     .or(spec);
    }

    private Stream<Host> notRetired() {
        return hosts.stream()
                    .filter(host -> host.state() != HostState.RETIRED);
    }

    private static Host replaced(Host other, Host host) {
        return other.name()
                    .equals(host.name())
               ? host
               : other;
    }
}
