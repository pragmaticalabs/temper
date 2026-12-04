package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;


/// The only Java code that runs `temper-terms` (r4 §0 claim 2; the call gate `TermsAccessArchTest` enforces it). Each method
/// runs one command of r3 §1 and returns a typed value: `Bytes` for a byte quantity, `Ppm` for `m`, `Count` for the unitless
/// values. A non-zero exit or any output not matching `^[0-9]+\n$` is a `Result` failure naming the command; there is never a
/// default. `installed()` is the only factory (r4 §1 deletes `pure`).
public final class TermsClient {
    private static final Cause STUB = Causes.cause("stub: not implemented");

    private final Path program;
    private final Runner runner;

    TermsClient(Path program, Runner runner) {
        this.program = program;
        this.runner = runner;
    }

    /// The client over the agent-side artifact (r3 §2.2: `$HOME/.temper/agent/temper-terms`) [marked guess: `user.home`
    /// stands for `$HOME`, equal for the agent's service user]. An absent artifact is not a failure here: each call
    /// reports it as `NotRun`.
    public static TermsClient installed() {
        return termsClient(Path.of(System.getProperty("user.home"), ".temper", "agent", "temper-terms"),
                           Runner::process);
    }

    static TermsClient termsClient(Path program, Runner runner) {
        return new TermsClient(program, runner);
    }

    // ---- get <term>: the raw terms of the terms file
    public Result<Bytes> memtotal() {
        return STUB.result();
    }

    /// `L`: user.slice memory.max.
    public Result<Bytes> l() {
        return STUB.result();
    }

    /// `t_L`: user-<T>.slice memory.max.
    public Result<Bytes> tL() {
        return STUB.result();
    }

    /// `S`: system.slice memory.max.
    public Result<Bytes> s() {
        return STUB.result();
    }

    /// `S_min`: system.slice memory.min.
    public Result<Bytes> sMin() {
        return STUB.result();
    }

    /// `C`: temperd's budget.
    public Result<Bytes> c() {
        return STUB.result();
    }

    /// `P`: temper-pg's memory.
    public Result<Bytes> p() {
        return STUB.result();
    }

    /// `A`: the agent service's memory.max.
    public Result<Bytes> a() {
        return STUB.result();
    }

    /// `m` in parts per million.
    public Result<Ppm> mPpm() {
        return STUB.result();
    }

    public Result<Bytes> arcCap() {
        return STUB.result();
    }

    public Result<Bytes> reserve() {
        return STUB.result();
    }

    public Result<Bytes> watermark() {
        return STUB.result();
    }

    /// The host's own `vm.min_free_kbytes` (E3).
    public Result<Count> minFreeKbytes() {
        return STUB.result();
    }

    /// The host's own `vm.watermark_scale_factor` (E3).
    public Result<Count> watermarkScaleFactor() {
        return STUB.result();
    }

    // ---- derive: every derive reads live and refuses 82 `memtotal-drop` when live total < file memtotal (r2 §1.2)
    public Result<Bytes> deriveQ() {
        return STUB.result();
    }

    public Result<Bytes> deriveBmax() {
        return STUB.result();
    }

    public Result<Bytes> deriveHNominal() {
        return STUB.result();
    }

    public Result<Bytes> deriveHeadroomBase() {
        return STUB.result();
    }

    public Result<Bytes> deriveAgentMemoryMax() {
        return STUB.result();
    }

    public Result<Bytes> deriveAgentXmx() {
        return STUB.result();
    }

    public Result<Bytes> deriveTemperdMemoryMax() {
        return STUB.result();
    }

    public Result<Bytes> deriveTemperdMemoryMin() {
        return STUB.result();
    }

    public Result<Bytes> deriveTemperdXmx() {
        return STUB.result();
    }

    // ---- live: the one live meminfo reader (r4 §0 claim 4)
    public Result<Bytes> liveTotal() {
        return STUB.result();
    }

    public Result<Bytes> liveFree() {
        return STUB.result();
    }

    public Result<Bytes> liveKreclaimable() {
        return STUB.result();
    }

    // ---- check and schema
    /// `check` prints nothing: the exit code is the answer (0, or 82 or 83 as a failure).
    public Result<Unit> check() {
        return STUB.result();
    }

    /// The one schema version the program parses.
    public Result<Count> schema() {
        return STUB.result();
    }

    private Result<Bytes> bytes(String... words) {
        return STUB.result();
    }

    private Result<Count> count(String... words) {
        return STUB.result();
    }

    private Result<Long> integer(String... words) {
        return STUB.result();
    }
}
