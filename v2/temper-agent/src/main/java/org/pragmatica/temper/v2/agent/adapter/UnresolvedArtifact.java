package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;

import static org.pragmatica.lang.Option.option;


/// #438: the cause `deps-unresolved` for a mutate control that ended on a dependency or plugin resolution failure (exit 16 has no other cause source). The partner of `job.sh`'s `deps_unresolved` for builds
/// (rc 6/9): both read the outer build's tail, from the LAST `Reactor Summary` line (a nested Maven's text printed by a test comes earlier), and write the same sentence, `deps-unresolved; <first coordinate>; <served text>`.
/// The log cannot tell a missing host seed from a change that names an artifact that does not exist, so the served text says both and never calls it infra (C-438-1).
public sealed interface UnresolvedArtifact {
    /// The text served after the coordinate; `job.sh` carries the same literal (`JobDepsUnresolvedTest` pins both to this constant).
    String SERVED = "artifact unresolved: missing host seed OR the change names an artifact that does not exist";
    String REACTOR_SUMMARY = "Reactor Summary";
    Pattern HIT = Pattern.compile("could not be resolved|Could not find artifact");
    Pattern ARTIFACT = Pattern.compile("Could not find artifact (\\S+)");
    Pattern PLUGIN = Pattern.compile("Plugin (\\S+) or one of its dependencies could not be resolved");
    int FALLBACK_LENGTH = 160;

    /// The cause for a log, none when the outer build's tail reports no resolution failure.
    static Option<String> cause(String log) {
        var tail = outerTail(log.replace("\r", ""));
        var hits = tail.lines().filter(line -> HIT.matcher(line).find()).toList();

        return option(hits.isEmpty()
                      ? null
                      : hits.getFirst()).map(first -> sentence(coordinate(hits, first)));
    }

    private static String outerTail(String log) {
        var at = log.lastIndexOf(REACTOR_SUMMARY);

        return at < 0
               ? log
               : log.substring(at);
    }

    private static String coordinate(List<String> hits, String first) {
        return firstGroup(hits, ARTIFACT).orElse(() -> firstGroup(hits, PLUGIN))
                         .or(() -> clipped(first));
    }

    private static Option<String> firstGroup(List<String> hits, Pattern pattern) {
        return option(hits.stream()
                          .map(pattern::matcher)
                          .filter(Matcher::find)
                          .map(found -> found.group(1))
                          .findFirst()
                          .orElse(null));
    }

    private static String clipped(String line) {
        var trimmed = line.strip();

        return trimmed.length() > FALLBACK_LENGTH
               ? trimmed.substring(0, FALLBACK_LENGTH)
               : trimmed;
    }

    private static String sentence(String coordinate) {
        return TicketCause.DEPS_UNRESOLVED.text() + "; " + coordinate + "; " + SERVED;
    }

    record unused() implements UnresolvedArtifact {}
}
