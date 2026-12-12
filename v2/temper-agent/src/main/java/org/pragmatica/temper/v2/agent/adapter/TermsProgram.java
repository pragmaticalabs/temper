package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.DriftTerms;
import org.pragmatica.temper.v2.agent.guard.GuardTerms;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.terms.Bytes;
import org.pragmatica.temper.v2.terms.Count;
import org.pragmatica.temper.v2.terms.Sha256;
import org.pragmatica.temper.v2.terms.TermsClient;


/// The terms the agent decides by, read through `TermsClient`, the one Java code that runs `temper-terms`, the one program that
/// turns the terms file into numbers (design 5.1; a second parser or a second hasher here is a second authority): `A`, `arc_cap`,
/// `reserve`, `disk_floor`, each one integer, and the sha-256 of the terms file, which the poll reports as `terms_sha256`
/// (`temper-terms sha256`, C-WP9-TERMS). Read at every use (MARKED GUESS G1: six short processes per poll, in exchange for a
/// terms file that is never stale); a refusal, an output that is not one integer, a program that cannot be started, one that
/// outlives the client's bound or an absent file is a failure, never a default. The program's path and the bound of a run are the
/// client's. `overlap` (C17) is the one optional term: `none` while the terms file carries none (the upper bound, `GuardTerms`), `some` once C17's measurement is installed; a malformed block fails the read, it is never `none`. The call gate (`TermsAccessArchTest`) pins
/// this class as one that may call the client; it names neither the program nor the terms file.
public record TermsProgram(TermsClient client, String workspace, List<String> extraRoots) implements TermsSource, DriftTermsSource {
    public TermsProgram(TermsClient client, String workspace, List<String> extraRoots) {
        extraRoots = List.copyOf(extraRoots);
        this.client = client;
        this.workspace = workspace;
        this.extraRoots = extraRoots;
        Components.nonNull(this);
    }

    public static TermsProgram termsProgram(TermsClient client, String workspace, List<String> extraRoots) {
        return new TermsProgram(client, workspace, extraRoots);
    }

    /// The production terms: the installed `temper-terms`. The one place outside the client module that names the installed
    /// client, so the agent's entry point stays off the call gate's pinned set (TermsAccessArchTest).
    public static TermsProgram installed(String workspace, List<String> extraRoots) {
        return termsProgram(TermsClient.installed(), workspace, extraRoots);
    }

    @Override
    public Result<AgentTerms> read() {
        return Result.all(client.a(),
                          client.arcCap(),
                          client.reserve(),
                          client.diskFloor(),
                          client.overlap(),
                          client.termsSha256())
                     .flatMap(this::terms);
    }

    /// The drift guard's terms (S-START): `Q` (`derive q`), `L` and `S` are the `memory.max` of `temper.slice`, `user.slice` and
    /// `system.slice`, and the two sysctl terms, each from the one program. MARKED GUESS: `L` and `S` name `user.slice` and `system.slice`
    /// as `TermsClient` documents them; the S-START rehearsal on a real host settles whether `Drift.read` agrees with them.
    @Override
    public Result<DriftTerms> drift() {
        return Result.all(client.deriveQ(),
                          client.l(),
                          client.s(),
                          client.minFreeKbytes(),
                          client.watermarkScaleFactor())
                     .flatMap(this::driftTerms);
    }

    private Result<DriftTerms> driftTerms(Bytes q, Bytes l, Bytes s, Count minFree, Count scale) {
        return DriftTerms.driftTerms(q.value(), l.value(), s.value(), minFree.value(), scale.value());
    }

    private Result<AgentTerms> terms(Bytes a,
                                     Bytes arcCap,
                                     Bytes reserve,
                                     Bytes diskFloor,
                                     Option<Bytes> overlap,
                                     Sha256 sha256) {
        return GuardTerms.guardTerms(arcCap.value(),
                                     reserve.value(),
                                     overlap.map(Bytes::value),
                                     diskFloor.value(),
                                     workspace,
                                     extraRoots)
                         .map(guard -> AgentTerms.agentTerms(a.value(),
                                                             guard,
                                                             sha256.value()));
    }
}
