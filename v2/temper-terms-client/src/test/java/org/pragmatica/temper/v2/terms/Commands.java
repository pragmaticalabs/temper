package org.pragmatica.temper.v2.terms;

import java.lang.reflect.InvocationTargetException;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;

/// The command set of r3 §1 as extended by C-WP9-TERMS (`get disk_floor`, `sha256`), one row per command: the client method, the arguments it must pass, the typed value 7 maps to.
/// A copy of the spec, kept apart from the client so a renamed term or a wrong type cannot agree with itself.
record Commands(String method, String arguments, Object seven) {
    static final Bytes BYTES = new Bytes(7);
    static final Count COUNT = new Count(7);
    /// What `sha256` prints in these tests: 64 lowercase hex characters (the client cannot tell a digest from any other 64).
    static final String HEX = "7".repeat(64);

    static List<Commands> all() {
        return List.of(row("memtotal", "get memtotal", BYTES),
                       row("l", "get L", BYTES),
                       row("tL", "get t_L", BYTES),
                       row("s", "get S", BYTES),
                       row("sMin", "get S_min", BYTES),
                       row("c", "get C", BYTES),
                       row("p", "get P", BYTES),
                       row("a", "get A", BYTES),
                       row("mPpm", "get m_ppm", new Ppm(7)),
                       row("arcCap", "get arc_cap", BYTES),
                       row("reserve", "get reserve", BYTES),
                       row("watermark", "get watermark", BYTES),
                       row("minFreeKbytes", "get min_free_kbytes", COUNT),
                       row("watermarkScaleFactor", "get watermark_scale_factor", COUNT),
                       row("diskFloor", "get disk_floor", BYTES),
                       row("overlap", "get overlap", Option.some(BYTES)),
                       row("deriveQ", "derive q", BYTES),
                       row("deriveBmax", "derive bmax", BYTES),
                       row("deriveHNominal", "derive h_nominal", BYTES),
                       row("deriveHeadroomBase", "derive headroom_base", BYTES),
                       row("deriveAgentMemoryMax", "derive agent memory_max", BYTES),
                       row("deriveAgentXmx", "derive agent xmx", BYTES),
                       row("deriveTemperdMemoryMax", "derive temperd memory_max", BYTES),
                       row("deriveTemperdMemoryMin", "derive temperd memory_min", BYTES),
                       row("deriveTemperdXmx", "derive temperd xmx", BYTES),
                       row("liveTotal", "live total", BYTES),
                       row("liveFree", "live free", BYTES),
                       row("liveKreclaimable", "live kreclaimable", BYTES),
                       row("check", "check", Unit.unit()),
                       row("schema", "schema", COUNT),
                       row("termsSha256", "sha256", new Sha256(HEX)));
    }

    private static Commands row(String method, String arguments, Object seven) {
        return new Commands(method, arguments, seven);
    }

    /// `check` prints nothing; every other command prints one integer.
    boolean printsNothing() {
        return method.equals("check");
    }

    /// `sha256` prints 64 hex characters, every other command but `check` one integer.
    boolean printsInteger() {
        return !printsNothing() && !method.equals("termsSha256");
    }

    /// The text this command prints for the number 7 (for `sha256`, for the digest `HEX`).
    String printedSeven() {
        return printsNothing() ? "" : printsInteger() ? "7\n" : HEX + "\n";
    }

    Result<?> call(TermsClient client) {
        try {
            return (Result<?>) TermsClient.class.getMethod(method).invoke(client);
        } catch (NoSuchMethodException | IllegalAccessException e) {
            throw new IllegalStateException("no such command method: " + method, e);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("command method threw: " + method, e.getCause());
        }
    }

    @Override
    public String toString() {
        return arguments;
    }
}
