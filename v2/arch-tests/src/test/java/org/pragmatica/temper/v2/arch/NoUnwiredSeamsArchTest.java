package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V208 F1: nothing in the agent's main classes stands in for a seam by saying yes. The first run of the wiring left
/// `entry/Unwired` and `adapter/UnwiredWriter` as the production job book's `revoke` and `retire` (`success(unit())`), so a revoked
/// job was re-adopted and a retired host kept its units while every component test was green. The rule is on two things: the names
/// (a class called `Unwired*` or `NoOp*`) and the shape (a method of a class that implements a seam of the agent whose body calls
/// nothing but `Result.success`, `Unit.unit` and `Option.none` and reads no field: it can only answer yes). A seam that is not yet
/// implemented is a failing one (it names what is pending); it is never a quiet success. The shape check does not see a lambda
/// handed out as a seam (an `invokedynamic`), which is why the AgentMain-level test pins the behaviour as well.
///
/// The stand-ins that are allowed are the ones that fail by naming what they wait for, and the register
/// (`pending-seams.tsv`, next to the agent's classes) is their single list (C-V211-SPLIT, C-V219 F3). It counts METHODS: a method of an
/// agent main class that builds an `AgentError.Pending` failure (in its body or a lambda of it) is a stand-in, and so is a top-level
/// `Pending*` class that has no such method; a class that mixes a real seam method with a pending one is flagged for the pending one. The
/// set of those equals the register's exact set, so adding a stand-in, or finishing one, turns the rule red until the register says so.
/// Each entry carries a tag (C-V219-F3): REQUIRED (wired by U1/U2, or the controller can state what it stands in for) or NEVER-SENT (the
/// controller cannot emit it: a controller file:line, and the components of the answer it stands in for). The U5 rehearsal refuses while
/// a REQUIRED entry is left; `AnswerLeavesTheAgentExtrasEmptyHttpTest` goes red the day the controller emits a NEVER-SENT component.
///
/// C-FAST-WIRING: the same rule at the whole agent's scope (every class under `org.pragmatica.temper.v2.agent`, production only). Every
/// public entry (a public method or constructor of a public type, the exact rule and its exemptions in `AgentWiring`) must be reached from
/// `AgentMain.main` or be named by a register row; one that is neither fails the rule, NAMING it. A seam that only a test constructs is
/// unreached, so a green unit test of an unwired class no longer hides it.
///
/// C-SSTART-RATCHET: the rule lands on main green as a ratchet. `unwired-baseline.txt` (next to this class) lists the entries unreached the day
/// it landed (S-START-b's wire rows, never register rows); the rule is red on an unreached entry the baseline lacks and on a baseline entry that
/// is now reached, so the wiring PR shrinks the baseline in the same PR, and S-START-b is done when the baseline is empty. The REQUIRED register
/// rows get the same treatment in `required-baseline.txt` (lead guess). The register itself is ratcheted too (C-V229-R1): every row, of any
/// tag, is a line of `register-baseline.txt`, because a register row exempts its method from the wiring ratchet above.
@AnalyzeClasses(packages = "org.pragmatica.temper.v2.agent", importOptions = ImportOption.DoNotIncludeTests.class)
class NoUnwiredSeamsArchTest {
    private static final String AGENT = "org.pragmatica.temper.v2.agent.";
    private static final String REGISTER = "/org/pragmatica/temper/v2/agent/pending-seams.tsv";
    private static final String UNWIRED_BASELINE_FILE = "unwired-baseline.txt";
    private static final String REQUIRED_BASELINE_FILE = "required-baseline.txt";
    private static final String REGISTER_BASELINE_FILE = "register-baseline.txt";
    /// REQUIRED by ruling (C-V219-F3): U1/U2 wire them, so no retag can move them out of the U5 precondition.
    private static final Set<String> REQUIRED_BY_RULING = Set.of("PendingUnitStop.stop", "JobBookWriter.accept", "JobBookWriter.start", "JobBookWriter.grant");
    /// Registered though they build no pending failure: a production method with no production caller yet, REQUIRED so the U5 rehearsal refuses
    /// while it is unwired (CTO 12-05; S-START wires `Drift.read`). The pin: the register holds exactly these besides the stand-ins.
    private static final Set<String> UNWIRED_REQUIRED = Set.of("Drift.read");
    /// `SourceMirror.provisioned` (CTO C-SSTART-B2-SOURCE, owner B5): the host's mirror of each repo, which the start unbundles into and nothing provisions.
    /// Registered before they exist (CTO C-V226-GUESSES, rehearsal precondition, each its own package): `--sha` as a source (the agent fetches
    /// `(repo, sha)` into the mirror from GitHub, no blob) and the gate step of a bundle build (`--gate` on by default, `--no-gate` records
    /// `gate=skipped`), and S4's reports as the findings source (CTO C-SEAL-FINDINGS: until it exists every ended unit seals its findings `not produced`, so the
    /// verdict is `LOST(findings-absent)` and never a pass). REQUIRED, so the U5 rehearsal refuses while they are unbuilt (`required-baseline.txt` is the
    /// rehearsal's first row: the ratchet is red until the line is deleted with the row); there is no method to find yet, so no existence check.
    private static final Set<String> PLANNED_REQUIRED = Set.of("SourceWorkspace.fromSha", "SourceGate.run", "FindingsSource.reports", "SourceMirror.provisioned");
    private static final Set<String> TAGS = Set.of("REQUIRED", "NEVER-SENT");
    private static final Pattern CONTROLLER_CITE = Pattern.compile("\\w+\\.java:\\d+(-\\d+)?");
    private static final Pattern LAMBDA_OF = Pattern.compile("lambda\\$(.+)\\$\\d+");
    private static final Set<String> ANSWERS_YES = Set.of("org.pragmatica.lang.Result.success",
                                                         "org.pragmatica.lang.Unit.unit",
                                                         "org.pragmatica.lang.Option.none");

    static List<String> byName(JavaClasses classes) {
        return classes.stream()
                      .filter(NoUnwiredSeamsArchTest::unfinishedName)
                      .map(JavaClass::getName)
                      .sorted()
                      .toList();
    }

    private static boolean unfinishedName(JavaClass type) {
        var name = type.getSimpleName();

        return name.contains("Unwired") || name.startsWith("NoOp") || name.startsWith("Noop") || name.endsWith("NoOp");
    }

    static List<String> byShape(JavaClasses classes) {
        return classes.stream()
                      .filter(type -> !type.isInterface())
                      .flatMap(type -> type.getMethods().stream())
                      .filter(NoUnwiredSeamsArchTest::implementsSeam)
                      .filter(NoUnwiredSeamsArchTest::answersYesOnly)
                      .map(method -> method.getFullName())
                      .sorted()
                      .toList();
    }

    private static boolean implementsSeam(JavaMethod method) {
        return method.getOwner()
                     .getAllRawInterfaces()
                     .stream()
                     .filter(seam -> seam.getName().startsWith(AGENT))
                     .anyMatch(seam -> seam.getMethods()
                                           .stream()
                                           .anyMatch(declared -> declared.getName().equals(method.getName())
                                                                && declared.getRawParameterTypes().size() == method.getRawParameterTypes().size()));
    }

    private static boolean answersYesOnly(JavaMethod method) {
        var calls = method.getCallsFromSelf();

        return method.getFieldAccesses().isEmpty()
               && !calls.isEmpty()
               && calls.stream().allMatch(call -> ANSWERS_YES.contains(call.getTargetOwner().getName() + "." + call.getName()));
    }

    /// The stand-ins of `classes`, as `Class.method`: every method that builds a pending failure (a lambda counts for the method that
    /// holds it), and a `Pending*` class that has no such method, by its name.
    static List<String> standIns(JavaClasses classes) {
        return classes.stream()
                      .filter(type -> !type.isInterface())
                      .flatMap(type -> standInsOf(type).stream())
                      .sorted()
                      .toList();
    }

    private static List<String> standInsOf(JavaClass type) {
        var methods = type.getMethods()
                          .stream()
                          .filter(NoUnwiredSeamsArchTest::buildsPending)
                          .map(method -> type.getSimpleName() + "." + holder(method))
                          .distinct()
                          .toList();

        return methods.isEmpty() && pendingName(type)
               ? List.of(type.getSimpleName())
               : methods;
    }

    private static boolean pendingName(JavaClass type) {
        return type.getEnclosingClass().isEmpty() && type.getSimpleName().startsWith("Pending");
    }

    private static boolean buildsPending(JavaMethod method) {
        return method.getCallsFromSelf()
                     .stream()
                     .anyMatch(call -> call.getTargetOwner().getName().equals(AGENT + "entry.AgentError$Pending") && call.getName().equals("pending"));
    }

    /// The source-level method of a compiled one: the lambda `lambda$grant$0` belongs to `grant`.
    private static String holder(JavaMethod method) {
        var lambda = LAMBDA_OF.matcher(method.getName());

        return lambda.matches() ? lambda.group(1) : method.getName();
    }

    /// One line of the register.
    record Entry(String seam, String tag, List<String> components, String cite, String reason) {
        static Entry parse(String line) {
            var columns = line.split("\t", -1);

            return new Entry(columns[0], columns[1], columns[2].equals("-") ? List.of() : List.of(columns[2].split(",")), columns[3], columns[4]);
        }

        boolean neverSent() {
            return tag.equals("NEVER-SENT");
        }
    }

    static List<Entry> register(String text) {
        return text.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).map(Entry::parse).toList();
    }

    private static List<Entry> productionRegister() throws IOException {
        try (var in = NoUnwiredSeamsArchTest.class.getResourceAsStream(REGISTER)) {
            return register(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /// What is wrong with the tags of `entries`: a tag that is neither, an entry by ruling that is not REQUIRED, a NEVER-SENT entry without a
    /// controller file:line or naming no answer component (or one the answer does not have), a REQUIRED one that names a citation.
    static List<String> tagViolations(List<Entry> entries, Class<? extends Record> answer) {
        var components = Stream.of(answer.getRecordComponents()).map(component -> component.getName()).toList();

        return entries.stream().flatMap(entry -> violationsOf(entry, components).stream()).sorted().toList();
    }

    private static List<String> violationsOf(Entry entry, List<String> answerComponents) {
        return Stream.of(!TAGS.contains(entry.tag()) ? entry.seam() + ": unknown tag " + entry.tag() : "",
                         REQUIRED_BY_RULING.contains(entry.seam()) && entry.neverSent() ? entry.seam() + ": required by ruling, tagged NEVER-SENT" : "",
                         entry.neverSent() && !CONTROLLER_CITE.matcher(entry.cite()).matches() ? entry.seam() + ": NEVER-SENT without a controller file:line" : "",
                         entry.neverSent() && entry.components().isEmpty() ? entry.seam() + ": NEVER-SENT names no answer component" : "",
                         !answerComponents.containsAll(entry.components()) ? entry.seam() + ": names a component the answer does not have" : "",
                         !entry.neverSent() && !entry.cite().equals("-") ? entry.seam() + ": REQUIRED carries a controller citation" : "",
                         entry.reason().isBlank() ? entry.seam() + ": no reason" : "")
                     .filter(violation -> !violation.isEmpty())
                     .toList();
    }

    /// The ratchet over the unreached public entries (C-SSTART-RATCHET): red on an entry the baseline does not hold and on a baseline entry
    /// that is now reached, each naming the entry and the way to fix it.
    static List<String> unwiredRatchet(List<String> unreached, Set<String> baseline) {
        return ratchet(unreached,
                       baseline,
                       ": unwired and not in " + UNWIRED_BASELINE_FILE + ": wire it from AgentMain.main, a new line in the baseline is never the fix",
                       ": reached from AgentMain.main and still in " + UNWIRED_BASELINE_FILE + ": delete the line, the wiring PR shrinks the baseline");
    }

    /// The ratchet over the REQUIRED register rows (C-SSTART-RATCHET, lead guess): the same two reds over the committed baseline of rows.
    static List<String> requiredRatchet(List<String> required, Set<String> baseline) {
        return ratchet(required,
                       baseline,
                       ": a REQUIRED register row not in " + REQUIRED_BASELINE_FILE + ": wire the seam, a new REQUIRED row is a new unwired seam",
                       ": in " + REQUIRED_BASELINE_FILE + " and no longer a REQUIRED register row: delete the line, the wiring PR shrinks the baseline");
    }

    /// The ratchet over EVERY register row, whatever its tag (C-V229-R1): a register row exempts its method from the wiring ratchet
    /// (`AgentWiring`), so a stand-in added with a NEVER-SENT row, which no other baseline holds, stayed green. A new row is red until its line is
    /// in `register-baseline.txt` (a deliberate, reviewable act in the same PR); a baseline line whose row is gone is red too.
    static List<String> registerRatchet(List<String> rows, Set<String> baseline) {
        return ratchet(rows,
                       baseline,
                       ": a register row not in " + REGISTER_BASELINE_FILE + ": add its line in this PR, a new row is a deliberate, reviewable act",
                       ": in " + REGISTER_BASELINE_FILE + " and no longer a register row: delete the line, finishing a stand-in shrinks the baseline");
    }

    private static List<String> ratchet(List<String> current, Set<String> baseline, String notInBaseline, String notCurrent) {
        return Stream.concat(current.stream().filter(entry -> !baseline.contains(entry)).map(entry -> entry + notInBaseline),
                             baseline.stream().filter(entry -> !current.contains(entry)).map(entry -> entry + notCurrent))
                     .sorted()
                     .toList();
    }

    /// The committed baseline `file` (next to this class, one entry per line, sorted): what `AgentWiring` could not reach, or the REQUIRED rows,
    /// the day the ratchet landed.
    static List<String> baselineLines(String file) throws IOException {
        try (var in = NoUnwiredSeamsArchTest.class.getResourceAsStream(file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().filter(line -> !line.isBlank()).toList();
        }
    }

    /// The entry without its `(File.java:line)` position: the position shifts with every edit of the file, the entry does not.
    private static String entryName(String described) {
        return described.substring(0, described.indexOf(" ("));
    }

    @ArchTest
    static void noClassOfTheAgent_isNamedForAnUnfinishedSeam(JavaClasses classes) {
        assertThat(byName(classes)).isEmpty();
    }

    @ArchTest
    static void noSeamImplementationOfTheAgent_onlyAnswersYes(JavaClasses classes) {
        assertThat(byShape(classes)).isEmpty();
    }

    @ArchTest
    static void theStandInsForAPendingSeam_areExactlyTheRegisteredSeamMethods(JavaClasses classes) throws IOException {
        var registered = productionRegister().stream().map(Entry::seam).toList();

        var expected = Stream.of(standIns(classes).stream(), UNWIRED_REQUIRED.stream(), PLANNED_REQUIRED.stream()).flatMap(stream -> stream).toList();

        assertThat(registered).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(registered).as("one line per seam method").doesNotHaveDuplicates();
    }

    @ArchTest
    static void theRegisterTags_followTheRuling(JavaClasses classes) throws IOException {
        var entries = productionRegister();

        assertThat(tagViolations(entries, AnswerBody.class)).isEmpty();
        assertThat(entries.stream().filter(entry -> REQUIRED_BY_RULING.contains(entry.seam())).map(Entry::tag)).as("stop, accept, start, grant: wired by S-START, so none stays; a leftover is REQUIRED")
                                                                                                          .isEmpty();
    }

    /// C-SSTART-RATCHET (lead guess, CTO settles): the REQUIRED rows are the committed `required-baseline.txt`: red on a new REQUIRED row and on a
    /// baseline row that is no longer REQUIRED. S-START-b is done when the baseline is empty, which is the U5 rehearsal's first row.
    @ArchTest
    static void theRequiredRegisterRows_areExactlyTheBaseline(JavaClasses classes) throws IOException {
        var required = productionRegister().stream().filter(entry -> !entry.neverSent()).map(Entry::seam).toList();

        assertThat(requiredRatchet(required, Set.copyOf(baselineLines(REQUIRED_BASELINE_FILE)))).as("REQUIRED rows against the baseline").isEmpty();
    }

    /// C-V229-R1: the register is ratcheted whatever the tag: its seams are exactly `register-baseline.txt`, so a new NEVER-SENT row cannot
    /// exempt a stand-in from the wiring ratchet without a reviewed baseline line.
    @ArchTest
    static void theRegisterRows_areExactlyTheBaseline(JavaClasses classes) throws IOException {
        var rows = productionRegister().stream().map(Entry::seam).toList();

        assertThat(registerRatchet(rows, Set.copyOf(baselineLines(REGISTER_BASELINE_FILE)))).as("register rows against the baseline").isEmpty();
    }

    @ArchTest
    static void theUnwiredSeamsOutsideTheStandIns_existAndAreRequired(JavaClasses classes) throws IOException {
        var entries = productionRegister().stream().filter(entry -> UNWIRED_REQUIRED.contains(entry.seam())).toList();

        assertThat(entries.stream().map(Entry::seam)).as("Drift.read is registered").containsExactlyInAnyOrderElementsOf(UNWIRED_REQUIRED);
        assertThat(entries.stream().map(Entry::tag)).as("Drift.read is REQUIRED").containsOnly("REQUIRED");
        assertThat(classes.get(AGENT + "drift.Drift").getMethods().stream().map(JavaMethod::getName)).as("the registered method exists").contains("read");
    }

    @ArchTest
    static void thePlannedSeams_areRegisteredAsRequired(JavaClasses classes) throws IOException {
        var entries = productionRegister().stream().filter(entry -> PLANNED_REQUIRED.contains(entry.seam())).toList();

        assertThat(entries.stream().map(Entry::seam)).as("--sha source, the gate step, the findings source and the mirror are registered").containsExactlyInAnyOrderElementsOf(PLANNED_REQUIRED);
        assertThat(entries.stream().map(Entry::tag)).as("all are REQUIRED").containsOnly("REQUIRED");
    }

    /// C-SEAL-FINDINGS: S4's reports are the findings source of the seal, and until one is wired every ended unit seals `not produced`. The row is
    /// REQUIRED and is a line of `required-baseline.txt`, the rehearsal's precondition: the rehearsal refuses while that baseline is not empty, so it
    /// refuses while ended units seal with absent findings.
    @ArchTest
    static void theFindingsSource_isARequiredRowThatTheRehearsalRefusesOn(JavaClasses classes) throws IOException {
        var row = productionRegister().stream().filter(entry -> entry.seam().equals("FindingsSource.reports")).toList();

        assertThat(row.stream().map(Entry::tag)).as("the register row").containsExactly("REQUIRED");
        assertThat(baselineLines(REQUIRED_BASELINE_FILE)).as("the rehearsal's precondition").contains("FindingsSource.reports");
    }

    /// C-SSTART-B2-SOURCE (owner B5): the host's mirror is provisioned by nobody yet, and a job whose mirror is absent is sealed `LOST(start-failed)`. The row is REQUIRED and
    /// a line of `required-baseline.txt`, so the rehearsal refuses while it is there.
    @ArchTest
    static void theMirrorProvisioning_isARequiredRowThatTheRehearsalRefusesOn(JavaClasses classes) throws IOException {
        var row = productionRegister().stream().filter(entry -> entry.seam().equals("SourceMirror.provisioned")).toList();

        assertThat(row.stream().map(Entry::tag)).as("the register row").containsExactly("REQUIRED");
        assertThat(baselineLines(REQUIRED_BASELINE_FILE)).as("the rehearsal's precondition").contains("SourceMirror.provisioned");
    }

    /// Instrument check: the tag rule is red on a wrong tag, so a green rule over the real register is a finding (C-V219-F3).
    @ArchTest
    static void theTagRule_flagsAWrongTag(JavaClasses classes) {
        var wrong = register(String.join("\n",
                                         "PendingUnitStop.stop\tNEVER-SENT\tacks\tPollTransaction.java:196\tstop",
                                         "JobBookWriter.discardOlderThan\tNEVER-SENT\t-\tPollTransaction.java:191\tdiscard",
                                         "HostExtras.unstated\tNEVER-SENT\tacks\t-\tthe extras",
                                         "HostExtras.other\tNEVER-SENT\twindow\tPollTransaction.java:196\tthe extras",
                                         "HostExtras.third\tMAYBE\tacks\t-\tthe extras",
                                         "JobBookWriter.start\tREQUIRED\t-\tPollTransaction.java:7\t"));

        assertThat(tagViolations(wrong, AnswerBody.class)).containsExactlyInAnyOrder("PendingUnitStop.stop: required by ruling, tagged NEVER-SENT",
                                                                                     "JobBookWriter.discardOlderThan: NEVER-SENT names no answer component",
                                                                                     "HostExtras.unstated: NEVER-SENT without a controller file:line",
                                                                                     "HostExtras.other: names a component the answer does not have",
                                                                                     "HostExtras.third: unknown tag MAYBE",
                                                                                     "JobBookWriter.start: REQUIRED carries a controller citation",
                                                                                     "JobBookWriter.start: no reason");
    }

    /// C-FAST-WIRING, as a ratchet (C-SSTART-RATCHET): the public production entries of the agent that `AgentMain.main` does not reach and the
    /// register does not name are exactly `unwired-baseline.txt`. A new one is red (wire it); one that is now reached is red too, so the wiring
    /// PR shrinks the baseline in the same PR. The failure message is the list of entries, one per line.
    @ArchTest
    static void everyPublicEntryOfTheAgent_isReachedFromMainOrNamedInTheRegister_orInTheBaseline(JavaClasses classes) throws IOException {
        var pending = productionRegister().stream().map(Entry::seam).collect(Collectors.toSet());
        var unreached = AgentWiring.unwired(classes, AGENT + "adapter.AgentMain", "main", pending).stream().map(NoUnwiredSeamsArchTest::entryName).toList();

        assertThat(unwiredRatchet(unreached, Set.copyOf(baselineLines(UNWIRED_BASELINE_FILE)))).as("public entries against the baseline of unreached ones").isEmpty();
    }

    /// The baseline files are one entry per line, sorted and without a repeat, so a diff of a shrinking PR shows only the deleted lines.
    @ArchTest
    static void theBaselines_areSortedAndHoldNoRepeat(JavaClasses classes) throws IOException {
        var unwired = baselineLines(UNWIRED_BASELINE_FILE);
        var required = baselineLines(REQUIRED_BASELINE_FILE);
        var register = baselineLines(REGISTER_BASELINE_FILE);

        assertThat(unwired).isSortedAccordingTo(String::compareTo).doesNotHaveDuplicates();
        assertThat(required).isSortedAccordingTo(String::compareTo).doesNotHaveDuplicates();
        assertThat(register).isSortedAccordingTo(String::compareTo).doesNotHaveDuplicates();
    }

    /// Instrument check (the failure input): the reachability rule names an orphan, what only the orphan reaches, and a seam
    /// implementation that is never instantiated, and passes what a plain call, a lambda, a method reference or a live instance reaches.
    @ArchTest
    static void theWiringRule_namesAnEntryNothingReaches_andOnlyThose(JavaClasses classes) {
        var control = new ClassFileImporter().importClasses(WiringFixture.class,
                                                            WiringFixture.Root.class,
                                                            WiringFixture.Called.class,
                                                            WiringFixture.ViaLambda.class,
                                                            WiringFixture.ViaReference.class,
                                                            WiringFixture.Seam.class,
                                                            WiringFixture.Live.class,
                                                            WiringFixture.Dead.class,
                                                            WiringFixture.Orphan.class,
                                                            WiringFixture.OnlyTheOrphanReaches.class);
        var named = AgentWiring.unwired(control, WiringFixture.Root.class.getName(), "main", Set.of())
                               .stream()
                               .map(entry -> entry.substring(0, entry.indexOf(" (")))
                               .toList();
        var fixture = WiringFixture.class.getName();

        assertThat(named).containsExactlyInAnyOrder(fixture + "$Dead#<init>()", fixture + "$Dead#answer()", fixture + "$Orphan#orphan()", fixture + "$OnlyTheOrphanReaches#reached()");
        assertThat(AgentWiring.unwired(control, WiringFixture.Root.class.getName(), "main", Set.of("Orphan.orphan", "OnlyTheOrphanReaches.reached", "Dead.<init>", "Dead.answer")))
                .as("a register row exempts an entry")
                .isEmpty();
    }

    @ArchTest
    static void theAnalysedSet_holdsTheEntryPointAndItsSeams(JavaClasses classes) {
        assertThat(classes.contain("org.pragmatica.temper.v2.agent.adapter.AgentMain")).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.agent.entry.JobBook")).isTrue();
    }

    /// Instrument check: the shape rule flags a seam that answers yes, so a green rule over the real classes is a finding.
    @ArchTest
    static void theShapeRule_flagsASeamThatOnlyAnswersYes(JavaClasses classes) {
        var control = new ClassFileImporter().importClasses(NoOpSeamFixture.class, org.pragmatica.temper.v2.agent.entry.AnswerExtras.class);

        assertThat(byShape(control)).containsExactly(NoOpSeamFixture.class.getName() + ".apply(" + "org.pragmatica.temper.v2.protocol.poll.AnswerBody)");
    }

    /// Instrument check: the stand-in rule counts seam METHODS: it flags a `Pending*` class, a seam method that only fails pending, and the
    /// one pending method of a class whose other seam methods do real work (C-V219 F3), and passes the methods that delegate or answer.
    @ArchTest
    static void theStandInRule_flagsEachPendingSeamMethod_andOnlyThem(JavaClasses classes) {
        var control = new ClassFileImporter().importClasses(PendingNamedFixture.class,
                                                            PendingShapeFixture.class,
                                                            MixedSeamFixture.class,
                                                            NoOpSeamFixture.class);

        assertThat(standIns(control)).containsExactlyInAnyOrder("PendingNamedFixture", "PendingShapeFixture.stop", "MixedSeamFixture.accept");
    }
}
