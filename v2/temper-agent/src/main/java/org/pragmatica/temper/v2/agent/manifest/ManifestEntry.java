package org.pragmatica.temper.v2.agent.manifest;

/// One expected test class: its top-level class name ([ReportIdentity]; a `@Nested` class is counted under its outer
/// class, a `@DisplayName` never names it: [ManifestRules]), the
/// workspace-relative directory of its module (`.` for the root project) and the plugin that runs it.
public record ManifestEntry(String module, String className, Runner runner) {
    public static ManifestEntry manifestEntry(String module, String className, Runner runner) {
        return new ManifestEntry(module, className, runner);
    }
}
