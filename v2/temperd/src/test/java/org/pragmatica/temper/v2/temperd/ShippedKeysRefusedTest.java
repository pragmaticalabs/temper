package org.pragmatica.temper.v2.temperd;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.pragmatica.terra.launcher.TerraLaunchPlan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;
import static org.assertj.core.api.Assertions.assertThat;


/// C-S3-KEYS (CTO): the controller serves no request with a placeholder or empty credential. The enforcer is the launch itself:
/// the shipped `terra.toml` declares the three built-in keys (tunnel, submit, admin) with their roles, and no shared `agent` key (CTO 2026-12-10: agent keys are per host, environment-only) and carries NO key value, so
/// Terra's launcher (frozen 96f7df9ae661, `LaunchHttp.apiKeys`) refuses to start a plan whose key is unset or blank, and no server
/// exists to answer a route. Failure input: the shipped file with no environment override. (Not covered, MARKED GUESS: an operator
/// who types a placeholder-looking value into the environment or the file; the launcher takes any non-blank text, and the frozen
/// launcher is not changed here.)
class ShippedKeysRefusedTest {
    private static final Path SHIPPED = Path.of("src/main/terra");
    private static final List<String> NAMES = List.of("tunnel", "submit", "admin");
    private static final Pattern SECTION = Pattern.compile("(?m)^\\[api_keys\\.(\\w+)\\]$");
    private static final String REFUSAL = "Invalid API-key configuration for entry ";

    @TempDir
    Path directory;

    @BeforeEach
    void copyShipped() throws IOException {
        try (var tree = Files.walk(SHIPPED)) {
            for (var source : tree.toList()) {
                var target = directory.resolve(SHIPPED.relativize(source).toString());

                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target);
                }
            }
        }

        Files.writeString(directory.resolve("resources.toml"),
                          "[database]\njdbc_url = \"jdbc:postgresql://localhost:1/none\"\n");
    }

    @Test
    void launch_shippedFileWithNoEnvironmentKeys_isRefusedNamingAnEntry() {
        var plan = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds());

        assertThat(plan.isFailure()).as("the launch of the shipped terra.toml with no key supplied").isTrue();
        plan.onFailure(cause -> assertThat(cause.message()).contains(REFUSAL));
    }

    @Test
    void check_shippedFile_reportsTheThreeBuiltInKeysAsDeploymentInputs_noSharedAgentKey() {
        var plan = TerraLaunchPlan.check(directory).await(timeSpan(15).seconds()).unwrap();

        assertThat(plan.unsuppliedInputs()).containsExactlyInAnyOrder("api_keys.tunnel.key",
                                                                      "api_keys.submit.key",
                                                                      "api_keys.admin.key");
    }

    @Test
    void shippedFile_carriesNoKeyValue_noPlaceholderAndNoLiteral() throws IOException {
        var text = Files.readString(directory.resolve("terra.toml"));

        assertThat(text).doesNotContain("replace-through-environment");
        assertThat(Pattern.compile("(?m)^key\\s*=").matcher(text).find()).as("a key = line in terra.toml").isFalse();
        assertThat(SECTION.matcher(text).results().map(found -> found.group(1)).toList()).containsExactlyInAnyOrderElementsOf(NAMES);
    }

    @Test
    void launch_oneKeyBlank_isRefused() throws IOException {
        withKeys("test-%s-key-0123456789abcdef0123", "admin");
        var plan = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds());

        assertThat(plan.isFailure()).as("the launch with a blank admin key").isTrue();
        plan.onFailure(cause -> assertThat(cause.message()).contains(REFUSAL + "admin"));
    }

    @Test
    void launch_oneKeyUnset_isRefused() throws IOException {
        withKeys("test-%s-key-0123456789abcdef0123", "tunnel");
        Files.writeString(directory.resolve("terra.toml"),
                          Files.readString(directory.resolve("terra.toml")).replaceAll("(?m)^key = \"\"\\R", ""));
        var plan = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds());

        assertThat(plan.isFailure()).as("the launch with the tunnel key unset").isTrue();
        plan.onFailure(cause -> assertThat(cause.message()).contains(REFUSAL + "tunnel"));
    }

    @Test
    void launch_allThreeKeysSupplied_isNotRefused() throws IOException {
        withKeys("test-%s-key-0123456789abcdef0123", "");
        var plan = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds());

        assertThat(plan.isSuccess()).as("the launch with three real keys: %s", plan).isTrue();
    }

    /// The shipped `terra.toml` with a key line under each section: `pattern` formatted with the entry name, blank for `blank`.
    private void withKeys(String pattern, String blank) throws IOException {
        var shipped = Files.readString(directory.resolve("terra.toml"));
        var keyed = SECTION.matcher(shipped).replaceAll(found -> found.group()
                                                                + "\nkey = \"" + (found.group(1)
                                                                                       .equals(blank)
                                                                                  ? ""
                                                                                  : pattern.formatted(found.group(1)))
                                                                + "\"");

        Files.writeString(directory.resolve("terra.toml"), keyed);
    }
}
