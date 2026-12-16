package org.pragmatica.temper.v2.controller;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import org.pragmatica.temper.v2.protocol.spec.RefusalReason;


/// One refusal of a ticket that only the refusing agent's version explains (`RefusalReason.versionBound`, C-352b): `host` refused it for `reason` while it ran `version`.
/// It counts only while that host's CURRENT agent version is still `version`; a host that was upgraded since is offered the ticket again.
public record VersionRefusal(HostName host, String version, RefusalReason reason) {
    public static VersionRefusal versionRefusal(HostName host, String version, RefusalReason reason) {
        return new VersionRefusal(host, version, reason);
    }

    /// True when `candidate` is the refusing host and its current agent version is the one that refused.
    public boolean standsAt(Host candidate) {
        return candidate.name()
                        .equals(host) && candidate.agentVersion()
                                                  .filter(version::equals)
                                                  .isPresent();
    }

    static final Comparator<VersionRefusal> STABLE = Comparator.comparing((VersionRefusal refusal) -> refusal.reason()
                                                                                                             .text())
                                                               .thenComparing(refusal -> refusal.host()
                                                                                                .text())
                                                               .thenComparing(VersionRefusal::version);

    /// The seal's detail (C-352c): every distinct refusal as `reason@host/version`, joined by `; `, sorted by reason, then host, then version, identical entries once. The same
    /// set of refusals gives the same string whatever order they arrived in.
    public static String detailOf(List<VersionRefusal> refusals) {
        return refusals.stream()
                       .distinct()
                       .sorted(STABLE)
                       .map(refusal -> refusal.reason()
                                              .text() + "@" + refusal.host()
                                                                     .text() + "/" + refusal.version())
                       .collect(Collectors.joining("; "));
    }
}
