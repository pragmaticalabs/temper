package org.pragmatica.temper.v2.protocol.record;

import java.util.HashSet;
import java.util.Set;

import org.pragmatica.temper.v2.protocol.check.Components;


/// The manifest result (VR3): the test classes the selection was expected to report, and the ones that reported.
/// `missing = expected − reported` gives rule 8; `drift = reported − expected` is information.
public record ManifestResult(Set<String> expected, Set<String> reported) {
    public ManifestResult(Set<String> expected, Set<String> reported) {
        this.expected = expected;
        this.reported = reported;
        Components.nonNull(this);
    }

    public ManifestResult(Set<String> expected, Set<String> reported) {
        expected = Set.copyOf(expected);
        reported = Set.copyOf(reported);
        this.expected = expected;
        this.reported = reported;
        Components.nonNull(this);
    }

    public static ManifestResult manifestResult(Set<String> expected, Set<String> reported) {
        return new ManifestResult(expected, reported);
    }

    public static ManifestResult unspecified() {
        return manifestResult(Set.of(), Set.of());
    }

    public boolean hasExpected() {
        return ! expected.isEmpty();
    }

    public Set<String> missing() {
        return difference(expected, reported);
    }

    public Set<String> drift() {
        return difference(reported, expected);
    }

    private static Set<String> difference(Set<String> from, Set<String> minus) {
        var result = new HashSet<>(from);

        result.removeAll(minus);

        return Set.copyOf(result);
    }
}
