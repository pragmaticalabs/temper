package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// The only Java code that runs `temper-terms` (r4 §0 claim 2; the call gate `TermsAccessArchTest` enforces it). Each method
/// runs one command of r3 §1 (as extended by C-WP9-TERMS: `get disk_floor` and `sha256`) and returns a typed value: `Bytes` for a byte quantity, `Ppm` for `m`, `Count` for the unitless
/// values (`Sha256` for the terms file's digest). A non-zero exit or any output not matching `^[0-9]+\n$` (`sha256`: `^[0-9a-f]{64}\n$`) is a `Result` failure naming the command; there is never a
/// default. A run is bounded (`Runner.PROCESS_BOUND`): a program that never exits is killed and the call fails `TimedOut`.
/// `installed()` is the only factory (r4 §1 deletes `pure`).
public final class TermsClient {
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
        return bytes("get", "memtotal");
    }

    /// `L`: user.slice memory.max.
    public Result<Bytes> l() {
        return bytes("get", "L");
    }

    /// `t_L`: user-<T>.slice memory.max.
    public Result<Bytes> tL() {
        return bytes("get", "t_L");
    }

    /// `S`: system.slice memory.max.
    public Result<Bytes> s() {
        return bytes("get", "S");
    }

    /// `S_min`: system.slice memory.min.
    public Result<Bytes> sMin() {
        return bytes("get", "S_min");
    }

    /// `C`: temperd's budget.
    public Result<Bytes> c() {
        return bytes("get", "C");
    }

    /// `P`: temper-pg's memory.
    public Result<Bytes> p() {
        return bytes("get", "P");
    }

    /// `A`: the agent service's memory.max.
    public Result<Bytes> a() {
        return bytes("get", "A");
    }

    /// `m` in parts per million.
    public Result<Ppm> mPpm() {
        return integer("get", "m_ppm").flatMap(Ppm::ppm);
    }

    public Result<Bytes> arcCap() {
        return bytes("get", "arc_cap");
    }

    public Result<Bytes> reserve() {
        return bytes("get", "reserve");
    }

    public Result<Bytes> watermark() {
        return bytes("get", "watermark");
    }

    /// The host's own `vm.min_free_kbytes` (E3).
    public Result<Count> minFreeKbytes() {
        return count("get", "min_free_kbytes");
    }

    /// The host's own `vm.watermark_scale_factor` (E3).
    public Result<Count> watermarkScaleFactor() {
        return count("get", "watermark_scale_factor");
    }

    /// `disk_floor`: the free bytes below which the agent refuses offers (C-WP9-TERMS).
    public Result<Bytes> diskFloor() {
        return bytes("get", "disk_floor");
    }

    /// `overlap` (C17): the one OPTIONAL term, the ARC bytes held in slab caches flagged reclaimable. `none` when the terms
    /// file carries no `[terms.overlap]` block (the program exits 84 `terms-optional-absent`: not measured yet, so the reserve
    /// guard keeps its upper bound); a present block is `some`, and any other outcome (a refusal such as a malformed block,
    /// output that is not one integer, a program that cannot run) is a failure, never `none`.
    public Result<Option<Bytes>> overlap() {
        return runner.run(program,
                          List.of("get", "overlap"))
                     .flatMap(Completed::optionalInteger)
                     .flatMap(this::optionalBytes);
    }

    // ---- derive: every derive reads live and refuses 82 `memtotal-drop` when live total < file memtotal (r2 §1.2)
    public Result<Bytes> deriveQ() {
        return bytes("derive", "q");
    }

    public Result<Bytes> deriveBmax() {
        return bytes("derive", "bmax");
    }

    public Result<Bytes> deriveHNominal() {
        return bytes("derive", "h_nominal");
    }

    public Result<Bytes> deriveHeadroomBase() {
        return bytes("derive", "headroom_base");
    }

    public Result<Bytes> deriveAgentMemoryMax() {
        return bytes("derive", "agent", "memory_max");
    }

    public Result<Bytes> deriveAgentXmx() {
        return bytes("derive", "agent", "xmx");
    }

    public Result<Bytes> deriveTemperdMemoryMax() {
        return bytes("derive", "temperd", "memory_max");
    }

    public Result<Bytes> deriveTemperdMemoryMin() {
        return bytes("derive", "temperd", "memory_min");
    }

    public Result<Bytes> deriveTemperdXmx() {
        return bytes("derive", "temperd", "xmx");
    }

    // ---- live: the one live meminfo reader (r4 §0 claim 4)
    public Result<Bytes> liveTotal() {
        return bytes("live", "total");
    }

    public Result<Bytes> liveFree() {
        return bytes("live", "free");
    }

    public Result<Bytes> liveKreclaimable() {
        return bytes("live", "kreclaimable");
    }

    // ---- check and schema
    /// `check` prints nothing: the exit code is the answer (0, or 82 or 83 as a failure).
    public Result<Unit> check() {
        return runner.run(program,
                          List.of("check"))
                     .flatMap(Completed::nothing);
    }

    /// The sha-256 of the terms file, as `temper-terms sha256` prints it: the only terms hasher on the agent side
    /// (C-WP9-TERMS). Anything but one 64-character lowercase hex line on exit 0 is a failure.
    public Result<Sha256> termsSha256() {
        return runner.run(program,
                          List.of("sha256"))
                     .flatMap(Completed::digest);
    }

    /// The one schema version the program parses.
    public Result<Count> schema() {
        return count("schema");
    }

    private Result<Bytes> bytes(String... words) {
        return integer(words).flatMap(Bytes::bytes);
    }

    private Result<Option<Bytes>> optionalBytes(Option<Long> value) {
        return value.map(number -> Bytes.bytes(number).map(Option::some))
                    .or(Result.success(Option.none()));
    }

    private Result<Count> count(String... words) {
        return integer(words).flatMap(Count::count);
    }

    private Result<Long> integer(String... words) {
        return runner.run(program,
                          List.of(words))
                     .flatMap(Completed::integer);
    }
}
