package org.pragmatica.temper.v2.ops;

import java.util.List;
import java.util.Map;
import java.util.Set;

/// The one place an ops test child process gets its environment. The build JVM's environment carries the build host's state
/// (bb-submit's BB_*, a Claude session's CLAUDE*, git's GIT_*, credentials such as SSH_AUTH_SOCK); a child that inherits it can
/// behave differently on a different host. Copied from the v1 `temper-test-support` `HermeticProcess` when the ops/v2 host-script
/// tests moved here (C-CI-V1-FROZEN: v2 does not depend on the v1 reactor), reduced to what these tests call: `builder` and
/// `cleared`. Same prefix and name lists as the original, so a child sees the same environment as it did in temper-dist.
/// NOT carried over [guess; settled by the owner or CTO]: the v1 child reaper (`ChildReaper`, run-wide child bound) and the
/// `HermeticLaunchRules` arch rule that fails the build on a raw `ProcessBuilder`; these tests start short-lived children that
/// the test waits for.
public final class HermeticProcess {
    /// Variable families of the build host that must not reach a child under test, stripped by prefix.
    public static final List<String> HOST_PREFIXES = List.of("BB_",
                                                             "TEMPER_",
                                                             "DL_",
                                                             "CLAUDE",
                                                             "ANTHROPIC_",
                                                             "GIT_",
                                                             "DOCKER_",
                                                             "HCLOUD_",
                                                             "GH_",
                                                             "GITHUB_",
                                                             "SSH_AUTH_SOCK",
                                                             "SSH_ASKPASS",
                                                             "AWS_",
                                                             "MAVEN_",
                                                             "XDG_");

    /// Single variables stripped by exact name: a prefix match would also take unrelated names (ENV -> ENVIRONMENT_NAME).
    public static final Set<String> HOST_NAMES = Set.of("KUBECONFIG",
                                                        "GNUPGHOME",
                                                        "SSH_CLIENT",
                                                        "SSH_CONNECTION",
                                                        "HTTP_PROXY",
                                                        "HTTPS_PROXY",
                                                        "ALL_PROXY",
                                                        "NO_PROXY",
                                                        "http_proxy",
                                                        "https_proxy",
                                                        "all_proxy",
                                                        "no_proxy",
                                                        "BASH_ENV",
                                                        "ENV",
                                                        "JAVA_TOOL_OPTIONS",
                                                        "_JAVA_OPTIONS",
                                                        "JDK_JAVA_OPTIONS",
                                                        "TMPDIR");

    private HermeticProcess() {}

    /// A builder for `command` whose environment has the host's families stripped.
    public static ProcessBuilder builder(String... command) {
        return builder(List.of(command));
    }

    /// A builder for `command` whose environment has the host's families stripped.
    public static ProcessBuilder builder(List<String> command) {
        return builder(command, Map.of());
    }

    /// A builder for `command`: the host's families stripped first, then only `env` added.
    public static ProcessBuilder builder(List<String> command, Map<String, String> env) {
        var builder = new ProcessBuilder(command);

        builder.environment().keySet().removeIf(HermeticProcess::hostVariable);
        builder.environment().putAll(env);
        return builder;
    }

    /// The builder with its environment emptied: the child sees only what the caller adds next.
    public static ProcessBuilder cleared(ProcessBuilder builder) {
        builder.environment().clear();
        return builder;
    }

    /// True when `name` is a host variable: an exact HOST_NAMES entry or a HOST_PREFIXES family member.
    public static boolean hostVariable(String name) {
        return HOST_NAMES.contains(name) || HOST_PREFIXES.stream().anyMatch(name::startsWith);
    }
}
