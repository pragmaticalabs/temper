package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


/// The instrument check: each mutant is a copy of `temper-provision` with one change, and the scenario that pins that behaviour must go red on it.
/// One ordering mutant per step (the step and its first `BEFORE` partner swap places), then the guards and the idempotence and ledger lines.
/// Mutants run side by side (`@Execution(CONCURRENT)`): each one owns its @TempDir, its fixture and its copy of the script, and the class shares only read-only inputs and the
/// synchronized ci-ok server.
@Execution(ExecutionMode.CONCURRENT)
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

    private static final java.util.regex.Pattern LABEL = java.util.regex.Pattern.compile("<<(.+?)>>");

    @ParameterizedTest
    @MethodSource("pairs")
    void swappingAPairIsRedByThatPairsAssertion(String[] pair) throws Exception {
        var original = Files.readString(ProvisionFixture.SCRIPT);

        killed("order:" + pair[0] + "/" + pair[1], original, reorder(original, pair), ProvisionScenarios::orderIsDeclared, "order " + pair[0] + " before " + pair[1]);
    }

    static Stream<Object[]> edits() {
        var rows = new ArrayList<Object[]>(List.of(
                // C-SH-PLAN 17: the S3 predicate always false (the provisioner's side; drift-read's side is DriftReadS3Test)
                edit("the S3 predicate is always false", "    if r.returncode != 0:\n        said_by", "    if False:\n        said_by",
                     ProvisionSeedScenarios::anotherIdentityWithPrivilegeIsRefusedBeforeAnyWrite, "s3Refused rc"),
                edit("S3 reads 83 (unread) as green", "    if r.returncode != 0:\n        said_by", "    if r.returncode not in (0, 83):\n        said_by",
                     ProvisionSeedScenarios::anUnreadReaderIsRefused, "s3Unread rc"),
                edit("S3 runs the working-tree drift-read", "    code = source_bytes(ctx, \"gate/lib/drift-read\")", "    code = open(os.path.join(ctx.args.src, \"ops/v2/gate/lib/drift-read\"), \"rb\").read()",
                     ProvisionSeedScenarios::theReaderIsLoadedFromTheTipCommit, "s3Commit refused by S3"),  // #307 F2: the LIB move's checkout gate refuses the dirty tree too (rc 3), so S3 not refusing is what fires
                edit("the foreign uid check removed", "        if passwd(ctx, name) is not None and not is_ours(ctx, name):", "        if False:",
                     ProvisionScenarios::foreignTemperRefused, "foreignTemperRefused r rc"),
                edit("the seed-host presence check removed", "    if listing.get(\"provision/seed-host\", 0) & 0o111 == 0:", "    if False:",
                     ProvisionScenarios::seedHostAbsentRefused, "seedHostAbsentRefused r rc"),
                edit("the flag preflight removed", "            if fl not in have:", "            if False:", ProvisionScenarios::flagAbsentRefused, "flagAbsentRefused r rc"),
                edit("md-P01 the tip shape check removed", "TIP = re.compile(r\"^[0-9a-f]{40}$\")", "TIP = re.compile(r\"^.*$\")",
                     (script, dir) -> ProvisionTermsScenarios.aTipThatIsNotFortyLowercaseHexIsAUsageErrorAndNothingIsWritten(script, dir, "HEAD"), "GAPS3 tip HEAD"),
                edit("the plan pass no longer stops on REFUSE", "            refused = refused or st == \"REFUSE\"", "            refused = False",
                     ProvisionScenarios::foreignFileRefusedBeforeAnyWrite, "foreignFileRefusedBeforeAnyWrite r rc"),
                edit("sudoers installed before visudo", "    ctx.run(\"visudo\", \"--check\", \"--file\", ctx.p(copy))\n    put_file(ctx, SUDOERS, SUDOERS_LINE.encode(), 0o440)\n",
                     "    put_file(ctx, SUDOERS, SUDOERS_LINE.encode(), 0o440)\n    ctx.run(\"visudo\", \"--check\", \"--file\", ctx.p(copy))\n",
                     ProvisionScenarios::visudoGuardsTheLine, "a rejected sudoers copy leaves no final file"),
                edit("the gate step never reports SKIP", "    return \"SKIP\", \"LIB is the tree of the ledgered tip %s\" % a.tip, \"\"", "    return \"DO\", \"LIB is the tree of the ledgered tip %s\" % a.tip, \"\"",
                     ProvisionScenarios::secondRunSkips, "secondRunSkips r rc"),  // #307 F2: no in-place LIB path, so a DO with no move fails the run (it acted nothing before)
                edit("the ledger's first two md5s swapped", "[\"provision\", *installed_digests(ctx), rows_revision(s)", "[\"provision\", *installed_digests(ctx)[::-1], rows_revision(s)",
                     ProvisionScenarios::result, "result ledger md5 rows (the substituted bytes as installed)"),
                edit("the allow lists keep temper and the v1 login", " | {\"root\"}) - {TEMPER, TPC, V1_LOGIN})", " | {\"root\"}))",
                     ProvisionScenarios::result, "result allow lists"),
                edit("a dry run acts", "        if not args.live:", "        if False:", ProvisionScenarios::dryWritesNothing, "dryWritesNothing banner"),
                edit("a failed step is reported as success", "        print(\"FAILED: %s\" % e)\n        return 4", "        print(\"FAILED: %s\" % e)\n        return 0",
                     ProvisionScenarios::resumes, "resumes first rc"),
                // L2 F2: what the package set, the subuid range and the subgid flag are
                edit("the package set shrinks to uidmap", "PACKAGES = (\"uidmap\", \"slirp4netns\", \"passt\")", "PACKAGES = (\"uidmap\",)",
                     ProvisionScenarios::packagesAndSubidRange, "packages exact set"),
                edit("the subgid flag is dropped", "\"--add-subuids\", block, \"--add-subgids\", block, TEMPER)", "\"--add-subuids\", block, TEMPER)",
                     ProvisionScenarios::packagesAndSubidRange, "subuid and subgid range flags"),
                edit("the subuid range moves", "SUBID_START, SUBID_COUNT = 100000, 65536", "SUBID_START, SUBID_COUNT = 200000, 65536", ProvisionScenarios::packagesAndSubidRange,
                     "subuid and subgid range flags"),
                // L2 F6: the seed-host skip rule, with a check that does not go through the fake
                // C-SH-PLAN 4: the skip test. `if last:` skips on ANY seed-host line (the terms md5 is not compared); `if True:` would skip a fresh host too and die in setup
                edit("the skip test does not compare the terms md5", "    if last and last[0][1] == \"seed-host\" and len(last[0]) > 3 and last[0][3] == md5(s[\"terms\"]):", "    if last and last[0][1] == \"seed-host\":",
                     ProvisionSeedScenarios::seedHostRunsAgainWhenTheLastLinesTermsDiffer, "seedTerms other terms md5 runs apply"),
                edit("the skip test reads the first seed-host line, not the last", "    last = act_lines(ctx, \"seed-host\", \"unseed\")[-1:]", "    last = act_lines(ctx, \"seed-host\", \"unseed\")[:1]",
                     ProvisionSeedScenarios::onlyTheLastSeedHostLineCounts, "seedLast the last line decides"),
                edit("an unseed line is not an act of the skip test", "    last = act_lines(ctx, \"seed-host\", \"unseed\")[-1:]", "    last = act_lines(ctx, \"seed-host\")[-1:]",
                     ProvisionSeedScenarios::anUnseedAfterTheLastSeedHostLineRunsApplyAgain, "seedUnseed apply runs after an unseed"),
                edit("seed-host's argv drops --rev", "    argv = [ctx.p(SEED_HOST), \"apply\", \"--tip\", a.tip, \"--rev\", rows_revision(s), \"--src\", a.src, \"--terra-tar\", tar, \"--release-record\", record]", "    argv = [ctx.p(SEED_HOST), \"apply\", \"--tip\", a.tip, \"--src\", a.src, \"--terra-tar\", tar, \"--release-record\", record]",
                     ProvisionSeedScenarios::seedHostGetsTheFixedArgv, "seedArgv exact argv"),
                edit("seed-host is given PROVISION_ROOT in its environment", "env={\"PATH\": FIXED_PATH, \"LC_ALL\": \"C\"}, capture_output=True, text=True, check=False)\n    if r.returncode != 0:\n        raise Failed(\"seed-host",
                     "env={\"PATH\": FIXED_PATH, \"LC_ALL\": \"C\", \"PROVISION_ROOT\": ctx.root}, capture_output=True, text=True, check=False)\n    if r.returncode != 0:\n        raise Failed(\"seed-host",
                     ProvisionSeedScenarios::seedHostGetsTheFixedArgv, "seedArgv the environment carries no PROVISION_ROOT"),
                edit("a seed-host that leaves no line is done", "    if not seed_done(ctx):\n        raise Failed(", "    if False:\n        raise Failed(",
                     ProvisionScenarios::noopSeedHostIsNotDone, "item2 seed-host noop rc"),
                edit("the rows seed-host rewrote are foreign", "    return re.fullmatch(rb\"\\S+\".join(parts), have, re.S) is not None", "    return have == want",
                     ProvisionTermsScenarios::aRunWhoseSeedHostRewroteTheRowsStillSucceeds, "R seed rewrote the rows rc"),
                // B5 r1 S3: temper.slice has one writer
                edit("the provisioner writes the user slice cap again (C-SH-PLAN 6: seed-host is the one writer)", "def act_seed(ctx, s):\n",
                     "def act_seed(ctx, s):\n    put_file(ctx, \"/etc/systemd/system/user-%s.slice.d/90-temper.conf\" % ctx.uid_t, b\"[Slice]\\nMemoryMax=infinity\\n\", 0o644)\n",
                     ProvisionSeedScenarios::theProvisionerNeverWritesTheUserSlice, "userSlice the provisioner never writes user-<T>.slice.d"),
                // B5 r1 items 1, 3, 4, 5, F8
                edit("a subid range overlap is not looked for", "        if lo < start + SUBID_COUNT and start < hi:", "        if False:",
                     (script, dir) -> ProvisionScenarios.rangeNeverOverlaps("both", script, dir), "item1 temper's range in etc/subuid overlaps another user's"),
                edit("a stale temper range is accepted", "    if passwd(ctx, TEMPER) is None and any(l.startswith(TEMPER + \":\") for f in", "    if False and any(l.startswith(TEMPER + \":\") for f in",
                     ProvisionScenarios::staleRangeRefused, "item1 stale temper range rc"),
                edit("a uid is ours without a provisioner record", "    return e is not None and recorded(ctx, name) == e[2] and locked(ctx, name)", "    return e is not None and locked(ctx, name)",
                     ProvisionScenarios::lookalikeTemperRefused, "item4 lookalike temper rc"),
                edit("a record for another uid is ours", "    return e is not None and recorded(ctx, name) == e[2] and locked(ctx, name)",
                     "    return e is not None and recorded(ctx, name) is not None and locked(ctx, name)",
                     (script, dir) -> ProvisionScenarios.replacedUidRefused("tpc", script, dir), "item4 replaced tpc rc"),
                edit("the record of a created uid is not written", "        record_created(ctx, TEMPER)\n", "        pass\n", ProvisionScenarios::secondRunSkips, "secondRunSkips r rc"),
                edit("the sudo target moves back to sbin", "GATE_BROKER = LIB + \"/gate/temper-gate\"", "GATE_BROKER = \"/usr/local/sbin/temper-gate\"",
                     ProvisionScenarios::sudoTargetIsThePlanPath, "item5 sudoers line"),
                edit("an open <A> conflict is not looked for", "not line.strip().startswith(\"#\") and \"<A>\" in line:", "not line.strip().startswith(\"#\") and False:",
                     (script, dir) -> ProvisionScenarios.openConflictRefused("rows: own row carries <A>", script, dir), "item3 rows: own row carries <A> rc"),
                edit("the dpkg-query format is read as -f=", "\"--show\", \"-f\", \"${Package}|${db:Status-Abbrev}|${Version}\\\\n\"", "\"--show\", \"-f=${Package}|${db:Status-Abbrev}|${Version}\\\\n\"",
                     ProvisionScenarios::secondRunSkips, "secondRunSkips r rc"),
                // L2 F3: every foreign-state guard turned into a DO survives only if no input reaches it
                foreign("a file that differs is installed over", "    return \"REFUSE\", \"%s exists and differs (bytes or mode %o)\" % (path, got)",
                     "    return \"DO\", path", "cron.allow other content"),
                foreign("a symlink is followed (root-io's REFUSE is a failure)", "    refuse = r.returncode in (11, 12) and not ctx.acting", "    refuse = r.returncode == 11 and not ctx.acting",
                        "symlinked authorized_keys"),
                foreign("the uid tpc check removed", "    for name in (TEMPER, TPC):", "    for name in (TEMPER,):", "uid tpc not ours"),
                foreign("a temper that is not locked is ours", "    return e is not None and recorded(ctx, name) == e[2] and locked(ctx, name)", "    return e is not None and recorded(ctx, name) == e[2]",
                        "unlocked recorded temper"),
                // B5 ruling R (C-B5-LEDGER-VALUES-R): --host, the terms from the commit, the readback, the ledger values and the append-iff-changed rule
                edit("md-P02 --host is optional", "    ap.add_argument(\"--host\", required=True)", "    ap.add_argument(\"--host\", default=\"cloudbb-11\")",
                     ProvisionTermsScenarios::anAbsentHostIsAUsageError, "R host absent"),
                edit("md-P03 --host takes any text", "HOST_ID = re.compile(r\"^[A-Za-z0-9][A-Za-z0-9._-]*$\")", "HOST_ID = re.compile(r\"^.*$\")",
                     (script, dir) -> ProvisionTermsScenarios.aHostThatIsNotAnIdTokenIsAUsageErrorAndNothingIsWritten(script, dir, ".hidden"), "R host .hidden"),
                edit("md-P04 an absent terms file is not named", "    if rel not in listing:\n        raise Refuse(\"terms-absent", "    if False:\n        raise Refuse(\"terms-absent",
                     ProvisionTermsScenarios::aHostWithNoTermsFileAtTheTipIsRefusedNamedAndNothingIsWritten, "R terms absent is named"),
                edit("md-P05 the terms readback is dropped", "        if p == TERMS_PATH and not terms_readback_ok(ctx, s):", "        if False:",
                     ProvisionTermsScenarios::aTermsFileThatReadsBackDifferentFromTheBlobIsAFailureAndNoLedgerLineIsAppended, "R readback mismatch names the terms file"),
                edit("md-P06 the readback compares nothing", "    return md5(read_bytes(ctx, TERMS_PATH) or b\"\") == md5(s[\"terms\"])", "    return read_bytes(ctx, TERMS_PATH) is not None",
                     ProvisionTermsScenarios::aTermsFileThatReadsBackDifferentFromTheBlobIsAFailureAndNoLedgerLineIsAppended, "R readback mismatch names the terms file"),
                edit("md-P07 differing installed terms are foreign", "restore=p == TERMS_PATH)", "restore=False)",
                     ProvisionTermsScenarios::aRerunWithOneInstalledTermsByteChangedRestoresTheBlobAndAppendsOneLine, "R terms byte rc"),
                edit("md-P08 every /etc/temper file is restored", "restore=p == TERMS_PATH)", "restore=True)", (script, dir) -> ProvisionScenarios.foreignRefused("rows differ after a run", script, dir),
                     "foreign rows differ after a run rc"),
                edit("md-P09 a restore rewrites the SKIP files too", "        if st == \"SKIP\":\n            continue\n        put_file(ctx, p, d, m)", "        put_file(ctx, p, d, m)",
                     ProvisionTermsScenarios::aTermsRestoreLeavesTheRowsSeedHostRewrittenAlone, "R restore rows left as seed-host wrote them"),
                edit("md-P10 a change appends no ledger line", "    if ctx.changing:\n        return \"DO\"", "    if False:\n        return \"DO\"",
                     ProvisionTermsScenarios::aOneStepChangeAppendsOneLine, "R one step change appends one line"),
                edit("md-P11 a full SKIP rerun appends a line", "    return \"SKIP\", \"no host byte changes: no ledger line\", \"\"", "    return \"DO\", \"append\", \"\"",
                     ProvisionTermsScenarios::aRerunWhoseEveryStepIsSkippedAppendsNoLedgerLine, "R skip rerun ledger step"),
                // md-P12 ("the tip counts as a host byte") retired in v310: the ledger step compares the last line only at the ledgered tip (any other tip is a gated move that
                // writes its own line), where the tip and the rows revision are equal by construction, so the mutant is equivalent.
                edit("md-P13 the last provision line is not compared", "    if ours[-1][1:3] != list(installed_digests(ctx)):", "    if False:",
                     ProvisionTermsScenarios::aRowsRewriteAfterTheLastLineIsRecordedByTheRerun, "R again appends one line"),
                edit("md-P14 the rows revision is not the unsubstituted rows' md5", "    return md5(s[\"rows\"])\n", "    return md5(s[\"rows\"] + b\"\\n\")\n", ProvisionScenarios::result,
                     "result ledger rev (md5 of the unsubstituted rows at the tip)"),
                edit("md-P15 the ledger sha is not the tip", "rows_revision(s), ctx.args.tip]", "rows_revision(s), \"0\" * 40]", ProvisionScenarios::result, "result ledger sha is --tip"),
                edit("md-P16 the ledger md5 of the rows is the unsubstituted bytes'", "[\"provision\", *installed_digests(ctx), rows_revision(s)", "[\"provision\", md5(s[\"rows\"]), md5(s[\"terms\"]), rows_revision(s)",
                     ProvisionScenarios::result, "result ledger md5 rows (the substituted bytes as installed)"),
                edit("md-P17 the terms are not installed from the blob", "(TERMS_PATH, s[\"terms\"], 0o644)", "(TERMS_PATH, s[\"terms\"] + b\"\\n\", 0o644)",
                     ProvisionTermsScenarios::theTermsFileInstalledIsTheCommittedBlobAtTheTipNotTheWorkingTree, "R terms blob rc"),
                edit("md-P18 the key file is written before sshd accepts the drop-in", "    put_file(ctx, SSHD_DROPIN, DROPIN_TEXT.encode(), 0o644)\n    try:",
                     "    put_file(ctx, KEY_FILE, s[\"key\"], 0o644)\n    put_file(ctx, SSHD_DROPIN, DROPIN_TEXT.encode(), 0o644)\n    try:", ProvisionTermsScenarios::aFailedSshdCheckIsAFailureNamingTheDropInAndNoReloadHappens, "sshd -t fails every sshd file is byte-identical"),
                edit("md-P19 sshd -t is not checked", "    if t.returncode != 0:  # nothing was reloaded", "    if False:  # nothing was reloaded",
                     ProvisionTermsScenarios::aFailedSshdCheckIsAFailureNamingTheDropInAndNoReloadHappens, "sshd -t fails rc"),
                edit("md-P20 sshd -T is not checked", "    if \"authorizedkeysfile \" + KEY_DIR + \"/\" + TEMPER not in seen:", "    if False:",
                     ProvisionTermsScenarios::aDropInThatDoesNotSelectTheRootOwnedKeyFileIsAFailureAndNoReloadHappens, "sshd -T selects no key rc"),
                foreign("md-P21 a mirror that is not a bare repository is skipped", "(\"REFUSE\", \"%s exists and is not a bare repository: left as it is\" % m)",
                        "(\"SKIP\", m)", "mirror is not a bare repository"),
                // C-V247-R1 round 2: only the lines changed this round (O-1206-VERIFY 3)
                edit("md-P31 the ledger step runs before seed-host", "    (\"seed-host\", plan_seed, act_seed),\n    (\"ledger\", plan_ledger, act_ledger),", "    (\"ledger\", plan_ledger, act_ledger),\n    (\"seed-host\", plan_seed, act_seed),",
                     ProvisionTermsScenarios::aSeedHostThatRewritesTheRowsInTheSameRunIsFollowedByALineCarryingTheRewrittenMd5, "R same run the last line is the provisioner's"),
                edit("md-P32 SUDO_USER absent is accepted", "    if not HOST_ID.fullmatch(owner) or owner in (\"root\", TEMPER):", "    if False:",
                     ProvisionTermsScenarios::anAbsentSudoUserIsRefusedBeforeAnyWrite, "SUDO_USER absent root unchanged"),
                edit("md-P33 SUDO_USER root is accepted", "or owner in (\"root\", TEMPER):", "or owner in (TEMPER,):",
                     ProvisionTermsScenarios::aSudoUserThatIsRootIsRefusedBeforeAnyWrite, "SUDO_USER root root unchanged"),
                edit("md-P23 the ledger md5s are the source's, not the read-back", "[\"provision\", *installed_digests(ctx), rows_revision(s)", "[\"provision\", md5(substitute(ctx, s[\"rows\"])), md5(s[\"terms\"]), rows_revision(s)",
                     ProvisionTermsScenarios::aTermsRestoreAfterSeedHostRewroteTheRowsRecordsTheRewrittenRowsMd5, "R rewritten line carries the md5 of the rows as installed (rewritten)"),
                edit("md-P24 a ledger-append failure is swallowed", "    check(ctx, rio(ctx, \"ledger-append\"", "    (lambda *a: None)(ctx, rio(ctx, \"ledger-append\"",
                     ProvisionTermsScenarios::aLedgerAppendThatFailsFailsTheRun, "R ledger-append failure rc"),
                edit("md-P25 rows that read back as other bytes are appended", "    if not installed_as_tip(ctx, s):", "    if False:",
                     ProvisionTermsScenarios::rowsThatReadBackAsOtherBytesThanTheTipInstallsAreAFailureAndNoLedgerLineIsAppended, "R rows readback mismatch rc"),
                edit("md-P26 the drop-in is not taken out again", "        if not existed:\n            removed = rio(", "        if False:\n            removed = rio(",
                     ProvisionTermsScenarios::aFailedSshdCheckIsAFailureNamingTheDropInAndNoReloadHappens, "sshd -t fails every sshd file is byte-identical"),
                edit("md-P27 the drop-in counts as present before", "    existed = exists(ctx, SSHD_DROPIN)", "    existed = True",
                     ProvisionTermsScenarios::aDropInThatDoesNotSelectTheRootOwnedKeyFileIsAFailureAndNoReloadHappens, "sshd -T selects no key every sshd file is byte-identical"),
                edit("md-P28 root's and the owner's settings are not compared", "        if sshd_view(ctx, user) != view:", "        if False:",
                     ProvisionTermsScenarios::aDropInThatChangesRootsSettingsIsAFailureAndIsRestored, "root's settings change rc"),
                edit("md-P29 the owner's login user is not compared", "    return [\"root\", owner_login()]", "    return [\"root\"]",
                     ProvisionTermsScenarios::aDropInThatChangesTheOwnersLoginUsersSettingsIsAFailureAndIsRestored, "the owner's settings change rc"),
                edit("md-P30 an absent terms file reads as empty terms (both terms-absent refusals out of the way)", "    if rel not in listing:\n        raise Refuse(\"terms-absent: the commit holds no ops/v2/%s\" % rel)\n    return source_bytes(ctx, rel)",
                     "    return source_bytes(ctx, rel) if rel in listing else b\"\"", ProvisionTermsScenarios::aHostWithNoTermsFileAtTheTipIsRefusedNamedAndNothingIsWritten, "R terms absent root unchanged"),
                edit("md-P36 a rerun appends a line when the last line already describes the installed bytes", "    return \"SKIP\", \"no host byte changes: no ledger line\", \"\"", "    return \"DO\", \"append\", \"\"",
                     ProvisionTermsScenarios::aRestoreStoppedBeforeItsAppendRerunsToSkipAndTheLastLineStillDescribesTheInstalledBytes, "R restore stop rerun skips the ledger step"),
                edit("md-P34 a last line that is not the provisioner's is not appended after", "    if lines[-1].split()[1:2] != [\"provision\"]:", "    if False:",
                     ProvisionTermsScenarios::aSeedHostLineAfterTheLastProvisionLineGetsAProvisionLineAfterIt, "R after seed the last line is the provisioner's"),
                foreign("a foreign ledger line 1 is accepted", "        return \"REFUSE\", \"ledger line 1 is not this provisioner's or seed-host's\", \"\"",
                        "        return \"SKIP\", \"ledger line 1\", \"\"", "foreign ledger line 1"),
                edit("md-k-b4 a drop-in that cannot be removed again is reported as the check's failure alone", "            if removed.returncode not in (0, 10):", "            if False:",
                     ProvisionTermsScenarios::aDropInThatCannotBeRemovedAgainIsAFailureThatSaysSo, "remove failure is named"),
                edit("md-k-b2a the owner check lets SUDO_USER temper through", "or owner in (\"root\", TEMPER):", "or owner in (\"root\",):",
                     ProvisionTermsScenarios::aSudoUserThatIsTemperIsRefusedBeforeAnyWrite, "SUDO_USER temper root unchanged"),
                foreign("md-k-m3 line 1 accepts any act id: gate", "    if lines[0].split()[1:2] not in ([\"provision\"], [\"seed-host\"]):", "    if False:",
                        "ledger line 1 is gate"),
                foreign("md-k-m3 line 1 accepts any act id: restore", "    if lines[0].split()[1:2] not in ([\"provision\"], [\"seed-host\"]):", "    if False:",
                        "ledger line 1 is restore"),
                foreign("md-k-m3 line 1 accepts any act id: unknown word", "    if lines[0].split()[1:2] not in ([\"provision\"], [\"seed-host\"]):", "    if False:",
                        "ledger line 1 is an unknown word")));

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
