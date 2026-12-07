package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One row of the record's per-module report counts (C-PARITY): the `<testcase>` elements of one module's `surefire-reports` or `failsafe-reports`, as the
/// testcases, how many failed or errored, and how many were skipped. `module` is the module's path in the workspace (`.` for the root project), `plugin` is `surefire` or `failsafe`.
/// The rows add up to `Counts` (testcases and failed per plugin); `skipped` is carried only here. `0 <= failed + skipped <= testcases` on every way in.
public record ModuleCount(String module, String plugin, int testcases, int failed, int skipped) {
    private static final Cause OUT_OF_BOUNDS = Causes.cause("A module count names a module and a plugin, and needs 0 <= failed + skipped <= testcases");

    /// Every way in is checked by the type itself; a constructor has no failure channel but an exception, and the JSON read turns it into a typed failure.
    public ModuleCount(String module, String plugin, int testcases, int failed, int skipped) {
        this.module = checked(module, plugin, testcases, failed, skipped).unwrap();
        this.plugin = plugin;
        this.testcases = testcases;
        this.failed = failed;
        this.skipped = skipped;
        Components.nonNull(this);
    }

    public static ModuleCount moduleCount(String module, String plugin, int testcases, int failed, int skipped) {
        return new ModuleCount(module, plugin, testcases, failed, skipped);
    }

    private static Result<String> checked(String module, String plugin, int testcases, int failed, int skipped) {
        return Verify.ensure(module, Verify.Is::notNull, OUT_OF_BOUNDS).filter(OUT_OF_BOUNDS,
                                                                               _ -> failed >= 0
                                                                                    && skipped >= 0
                                                                                    && failed + skipped <= testcases);
    }
}
