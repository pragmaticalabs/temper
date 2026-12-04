package org.pragmatica.temper.dist.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


/// The instrument check: each mutant is a copy of `temper-provision` with one change, and the scenario that pins that behaviour must go red on it.
/// One ordering mutant per step (the step and its first `BEFORE` partner swap places), then the guards and the idempotence and ledger lines.
class ProvisionMutantTest {
    @TempDir
    Path work;

    interface Scenario {
        void run(Path script, Path work) throws Exception;
    }

    static Stream<String> steps() {
        return ProvisionScenarios.STEPS.stream();
    }

    /// Swaps the step's entry with its first partner's in the STEPS table.
    static String reorder(String script, String step) {
        var pair = ProvisionScenarios.BEFORE.stream().filter(p -> p[0].equals(step) || p[1].equals(step)).findFirst().orElseThrow();
        var lines = new ArrayList<>(List.of(script.split("\n", -1)));
        int a = entry(lines, pair[0]);
        int b = entry(lines, pair[1]);
        var t = lines.get(a);

        lines.set(a, lines.get(b));
        lines.set(b, t);

        return String.join("\n", lines);
    }

    private static int entry(List<String> lines, String step) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith("    (\"" + step + "\", plan_")) {
                return i;
            }
        }

        throw new AssertionError("no STEPS entry for " + step);
    }

    private Path mutant(String text) throws IOException {
        var p = Files.createTempFile(work, "mutant", "");

        Files.writeString(p, text);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));

        return p;
    }

    /// The mutant must turn the scenario red; the first red assertion is printed (it lands in the run's XML) so a green run still shows WHY each one died.
    private void killed(String label, String original, String mutated, Scenario scenario) throws Exception {
        assertThat(mutated).as("the mutation applied").isNotEqualTo(original);

        var m = mutant(mutated);
        var dir = Files.createTempDirectory(work, "case");
        var thrown = assertThatThrownBy(() -> scenario.run(m, dir)).as("the scenario goes red on the mutant").isInstanceOf(AssertionError.class).actual();

        System.out.println("MUTANT-RED [" + label + "] " + thrown.getMessage().replaceAll("\\s+", " ").strip().substring(0, Math.min(220, thrown.getMessage().replaceAll("\\s+", " ").strip().length())));
    }

    @ParameterizedTest
    @MethodSource("steps")
    void movingAStepAcrossItsPartnerIsRed(String step) throws Exception {
        var original = Files.readString(ProvisionFixture.SCRIPT);

        killed("order:" + step, original, reorder(original, step), ProvisionScenarios::freshLive);
    }

    static Stream<Object[]> edits() {
        return Stream.of(
                edit("the v1 login check removed", "    if passwd(ctx, V1_LOGIN) is not None:", "    if False:", ProvisionScenarios::aetherRefused),
                edit("the foreign uid temper check removed", "    if passwd(ctx, TEMPER) is not None and not is_ours(ctx, TEMPER, TEMPER_GECOS):", "    if False:",
                     ProvisionScenarios::foreignTemperRefused),
                edit("the seed-host presence check removed", "    if not (os.path.isfile(sd) and not os.path.islink(sd) and os.access(sd, os.X_OK)):", "    if False:",
                     ProvisionScenarios::seedHostAbsentRefused),
                edit("the flag preflight removed", "            if fl not in have:", "            if False:", ProvisionScenarios::flagAbsentRefused),
                edit("the live tip check removed", "    if a.live and a.live != ctx.tip:", "    if False:", ProvisionScenarios::wrongTipRefused),
                edit("the plan pass no longer stops on REFUSE", "            refused = refused or st == \"REFUSE\"", "            refused = False",
                     ProvisionScenarios::foreignFileRefusedBeforeAnyWrite),
                edit("sudoers installed before visudo", "    try:\n        ctx.run(\"visudo\", \"--check\", \"--file\", aside)",
                     "    os.rename(aside, ctx.p(SUDOERS))\n    aside = ctx.p(SUDOERS)\n    try:\n        ctx.run(\"visudo\", \"--check\", \"--file\", aside)", ProvisionScenarios::visudoGuardsTheLine),
                edit("the gate step never reports SKIP", "        return \"SKIP\", \"gate and lib files\", \"\"", "        return \"DO\", \"gate and lib files\", \"\"", ProvisionScenarios::secondRunSkips),
                edit("the ledger's first two md5s swapped", "[\"provision\", md5(t[0][1]), md5(t[1][1])", "[\"provision\", md5(t[1][1]), md5(t[0][1])", ProvisionScenarios::result),
                edit("the allow lists keep temper and the v1 login", "    return sorted((names | {\"root\"}) - {TEMPER, TPC, V1_LOGIN})", "    return sorted(names | {\"root\"})",
                     ProvisionScenarios::result),
                edit("a dry run acts", "        if not args.live:", "        if False:", ProvisionScenarios::dryWritesNothing),
                edit("a failed step is reported as success", "        print(\"FAILED: %s\" % e)\n        return 4", "        print(\"FAILED: %s\" % e)\n        return 0",
                     ProvisionScenarios::resumes));
    }

    private static Object[] edit(String name, String from, String to, Scenario scenario) {
        return new Object[] {name, from, to, scenario};
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("edits")
    void aGuardRemovedIsRed(String name, String from, String to, Scenario scenario) throws Exception {
        var original = Files.readString(ProvisionFixture.SCRIPT);

        assertThat(original).as("the anchor exists: " + name).contains(from);
        killed(name, original, original.replace(from, to), scenario);
    }
}
