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

    /// One mutant per BEFORE pair (15 distinct swaps; the old one-per-step form ran packages and user-temper as the same mutant and never swapped four pairs).
    static Stream<org.junit.jupiter.params.provider.Arguments> pairs() {
        return ProvisionScenarios.BEFORE.stream().map(p -> org.junit.jupiter.params.provider.Arguments.of((Object) p));
    }

    /// Swaps the two entries of the pair in the STEPS table.
    static String reorder(String script, String[] pair) {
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

    /// The mutant must turn the scenario red BY the assertion named in `fired`: every label in the failure message is printed (it lands in the run's
    /// XML, whole), and a death by a crashed run (`RUN-CRASH`, a fake tool that needed the swapped step) or by another assertion is not a RED.
    private void killed(String label, String original, String mutated, Scenario scenario, String fired) throws Exception {
        assertThat(mutated).as("the mutation applied").isNotEqualTo(original);

        var m = mutant(mutated);
        var dir = Files.createTempDirectory(work, "case");
        var thrown = assertThatThrownBy(() -> scenario.run(m, dir)).as("the scenario goes red on the mutant").isInstanceOf(AssertionError.class).actual();
        var message = thrown.getMessage();
        var labels = new ArrayList<String>();
        var found = LABEL.matcher(message);

        while (found.find()) {
            labels.add(found.group(1));
        }

        System.out.println("MUTANT-RED [" + label + "] expected=<<" + fired + ">> fired=" + labels + " :: " + message.replaceAll("\\s+", " ").strip());
        assertThat(labels).as("[%s] the assertion that fired", label).isNotEmpty().noneMatch(l -> l.startsWith("RUN-CRASH")).contains(fired);
    }

    private static final java.util.regex.Pattern LABEL = java.util.regex.Pattern.compile("<<([^>]+)>>");

    @ParameterizedTest
    @MethodSource("pairs")
    void swappingAPairIsRedByThatPairsAssertion(String[] pair) throws Exception {
        var original = Files.readString(ProvisionFixture.SCRIPT);

        killed("order:" + pair[0] + "/" + pair[1], original, reorder(original, pair), ProvisionScenarios::orderIsDeclared, "order " + pair[0] + " before " + pair[1]);
    }

    static Stream<Object[]> edits() {
        var rows = new ArrayList<Object[]>(List.of(
                edit("the v1 login check removed", "    if passwd(ctx, V1_LOGIN) is not None:", "    if False:", ProvisionScenarios::aetherRefused, "aetherRefused r rc"),
                edit("the foreign uid temper check removed", "    if passwd(ctx, TEMPER) is not None and not is_ours(ctx, TEMPER, TEMPER_GECOS):", "    if False:",
                     ProvisionScenarios::foreignTemperRefused, "foreignTemperRefused r rc"),
                edit("the seed-host presence check removed", "    if not (os.path.isfile(sd) and not os.path.islink(sd) and os.access(sd, os.X_OK)):", "    if False:",
                     ProvisionScenarios::seedHostAbsentRefused, "seedHostAbsentRefused r rc"),
                edit("the flag preflight removed", "            if fl not in have:", "            if False:", ProvisionScenarios::flagAbsentRefused, "flagAbsentRefused r rc"),
                edit("the live tip check removed", "    if a.live and a.live != ctx.tip:", "    if False:", ProvisionScenarios::wrongTipRefused, "wrongTipRefused r rc"),
                edit("the plan pass no longer stops on REFUSE", "            refused = refused or st == \"REFUSE\"", "            refused = False",
                     ProvisionScenarios::foreignFileRefusedBeforeAnyWrite, "foreignFileRefusedBeforeAnyWrite r rc"),
                edit("sudoers installed before visudo", "    try:\n        ctx.run(\"visudo\", \"--check\", \"--file\", aside)",
                     "    os.rename(aside, ctx.p(SUDOERS))\n    aside = ctx.p(SUDOERS)\n    try:\n        ctx.run(\"visudo\", \"--check\", \"--file\", aside)",
                     ProvisionScenarios::visudoGuardsTheLine, "visudo runs before the final file exists"),
                edit("the gate step never reports SKIP", "        return \"SKIP\", \"gate and lib files\", \"\"", "        return \"DO\", \"gate and lib files\", \"\"",
                     ProvisionScenarios::secondRunSkips, "secondRunSkips acts nothing"),
                edit("the ledger's first two md5s swapped", "[\"provision\", md5(t[0][1]), md5(t[1][1])", "[\"provision\", md5(t[1][1]), md5(t[0][1])",
                     ProvisionScenarios::result, "result ledger md5 rows"),
                edit("the allow lists keep temper and the v1 login", "    return sorted((names | {\"root\"}) - {TEMPER, TPC, V1_LOGIN})", "    return sorted(names | {\"root\"})",
                     ProvisionScenarios::result, "result allow lists"),
                edit("a dry run acts", "        if not args.live:", "        if False:", ProvisionScenarios::dryWritesNothing, "dryWritesNothing banner"),
                edit("a failed step is reported as success", "        print(\"FAILED: %s\" % e)\n        return 4", "        print(\"FAILED: %s\" % e)\n        return 0",
                     ProvisionScenarios::resumes, "resumes first rc"),
                // L2 F2: what the package set, the subuid range and the subgid flag are
                edit("the package set shrinks to uidmap", "PACKAGES = (\"uidmap\", \"slirp4netns\", \"passt\")", "PACKAGES = (\"uidmap\",)",
                     ProvisionScenarios::packagesAndSubidRange, "packages exact set"),
                edit("the subgid flag is dropped", "\"--add-subuids\", SUBID_RANGE, \"--add-subgids\", SUBID_RANGE, TEMPER)", "\"--add-subuids\", SUBID_RANGE, TEMPER)",
                     ProvisionScenarios::packagesAndSubidRange, "subuid and subgid range flags"),
                edit("the subuid range moves", "SUBID_RANGE = \"100000-165535\"", "SUBID_RANGE = \"200000-265535\"", ProvisionScenarios::packagesAndSubidRange,
                     "subuid and subgid range flags"),
                // L2 F6: the seed-host skip rule, with a check that does not go through the fake
                edit("seed-host is skipped on line 1 alone", "    if len(lines) > 1:", "    if len(lines) > 0:", ProvisionScenarios::seedHostRunsWhenTheLedgerHasOnlyLineOne,
                     "seed-host runs on line 1 alone"),
                edit("seed-host is never skipped", "    if len(lines) > 1:", "    if len(lines) > 99:", ProvisionScenarios::seedHostIsSkippedOnASeedHostLine,
                     "seed-host is skipped on a seed-host line"),
                // L2 F3: every foreign-state guard turned into a DO survives only if no input reaches it
                foreign("a file that differs is installed over", "    return \"REFUSE\", \"%s exists and differs (bytes or mode %o)\" % (path, mode_of(path))",
                     "    return \"DO\", path", "cron.allow other content"),
                foreign("a symlink is followed", "        return \"REFUSE\", \"%s is a symlink\" % path", "        return \"SKIP\", path",
                        "symlinked authorized_keys"),
                foreign("the uid tpc check removed", "    if passwd(ctx, TPC) is not None and not is_ours(ctx, TPC, TPC_GECOS):", "    if False:", "uid tpc not ours"),
                foreign("a temper that is not locked is ours", "    return e is not None and e[4] == gecos and locked(ctx, name)", "    return e is not None and e[4] == gecos",
                        "unlocked temper with our GECOS"),
                foreign("a foreign ledger line 1 is accepted", "        return \"REFUSE\", \"ledger line 1 is not this provisioner's\", \"\"",
                        "        return \"SKIP\", \"ledger line 1\", \"\"", "foreign ledger line 1")));

        return rows.stream();
    }

    private static Object[] edit(String name, String from, String to, Scenario scenario, String fired) {
        return new Object[] {name, from, to, scenario, fired};
    }

    /// A foreign-state edit: the scenario is `foreignRefused` for one input, and the assertion that must fire is that input's exit-code check.
    private static Object[] foreign(String name, String from, String to, String input) {
        return edit(name, from, to, (script, dir) -> ProvisionScenarios.foreignRefused(input, script, dir), "foreign " + input + " rc");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("edits")
    void aGuardRemovedIsRed(String name, String from, String to, Scenario scenario, String fired) throws Exception {
        var original = Files.readString(ProvisionFixture.SCRIPT);

        assertThat(original).as("the anchor exists: " + name).contains(from);
        killed(name, original, original.replace(from, to), scenario, fired);
    }
}
