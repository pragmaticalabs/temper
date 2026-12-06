package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;

/// The ticket-id mint rules (C-V211-MINT): `TicketId.fresh()` is the only way a new ticket id comes into being. A top-level
/// class other than `TicketId` is red when it
///
/// - OWN-MINT: both draws from a generator (`UUID.randomUUID`, `UUID.nameUUIDFromBytes`, or any use of `Random`, `SecureRandom`,
///   `ThreadLocalRandom`, `SplittableRandom`) and builds a `TicketId` (`ticketId`, `fromWire`, the constructor, or a reference to
///   one of them): a UUID made into a ticket id is refused by the strict format, and the draw is `fresh()`'s alone;
/// - CONSTRUCTOR: calls the `TicketId` constructor at all (a parse goes through `ticketId` or `fromWire`, a new id through `fresh`).
///
/// The test is by top-level class (a lambda and a nested record belong to it), so the draw and the build need not share a method.
/// A tripwire for the way the id was once minted, not a proof: a draw from a library class not listed here, or an id assembled
/// from a text passed in, is not seen.
final class TicketMint {
    static final String TICKET_ID = "org.pragmatica.temper.v2.protocol.record.TicketId";
    private static final Set<String> GENERATORS = Set.of("java.util.Random",
                                                         "java.security.SecureRandom",
                                                         "java.util.concurrent.ThreadLocalRandom",
                                                         "java.util.SplittableRandom");
    private static final Set<String> UUID_DRAWS = Set.of("randomUUID", "nameUUIDFromBytes");
    private static final Set<String> BUILDS = Set.of("ticketId", "fromWire", "<init>");

    private TicketMint() {}

    static List<String> violations(JavaClasses classes) {
        return classes.stream()
                      .filter(type -> !TICKET_ID.equals(topLevel(type)))
                      .map(TicketMint::topLevel)
                      .distinct()
                      .flatMap(top -> violationsOf(classes, top))
                      .sorted()
                      .toList();
    }

    private static Stream<String> violationsOf(JavaClasses classes, String top) {
        var accesses = classes.stream().filter(type -> topLevel(type).equals(top)).flatMap(TicketMint::accesses).toList();
        var draws = accesses.stream().anyMatch(TicketMint::draws);
        var builds = accesses.stream().filter(TicketMint::builds).toList();
        var constructs = builds.stream().anyMatch(access -> "<init>".equals(access.getTarget().getName()));

        return Stream.of(draws && !builds.isEmpty() ? "OWN-MINT " + top : "",
                         constructs ? "CONSTRUCTOR " + top : "")
                     .filter(text -> !text.isEmpty());
    }

    private static Stream<JavaAccess<?>> accesses(JavaClass type) {
        return Stream.<Set<? extends JavaAccess<?>>>of(type.getMethodCallsFromSelf(),
                                                        type.getConstructorCallsFromSelf(),
                                                        type.getMethodReferencesFromSelf(),
                                                        type.getConstructorReferencesFromSelf())
                     .flatMap(Set::stream)
                     .map(access -> (JavaAccess<?>) access);
    }

    private static boolean draws(JavaAccess<?> access) {
        var owner = access.getTargetOwner().getName();

        return GENERATORS.contains(owner) || "java.util.UUID".equals(owner) && UUID_DRAWS.contains(access.getTarget().getName());
    }

    private static boolean builds(JavaAccess<?> access) {
        return TICKET_ID.equals(access.getTargetOwner().getName()) && BUILDS.contains(access.getTarget().getName());
    }

    private static String topLevel(JavaClass type) {
        return type.getName().replaceFirst("\\$.*$", "");
    }
}
