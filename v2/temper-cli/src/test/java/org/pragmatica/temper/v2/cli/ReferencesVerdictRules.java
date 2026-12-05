package org.pragmatica.temper.v2.cli;

import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

/// A fixture for CliNeverRecomputesTest: a class that names `VerdictRules`, so the scan is shown to be able to fail.
final class ReferencesVerdictRules {
    static Class<?> rules() {
        return VerdictRules.class;
    }

    private ReferencesVerdictRules() {}
}
