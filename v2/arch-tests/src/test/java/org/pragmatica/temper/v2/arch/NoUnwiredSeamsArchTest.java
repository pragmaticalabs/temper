package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;

import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import org.pragmatica.temper.v2.agent.adapter.HostExtras;
import org.pragmatica.temper.v2.agent.adapter.JobBookWriter;
import org.pragmatica.temper.v2.agent.adapter.PendingUnitStop;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V208 F1: nothing in the agent's main classes stands in for a seam by saying yes. The first run of the wiring left
/// `entry/Unwired` and `adapter/UnwiredWriter` as the production job book's `revoke` and `retire` (`success(unit())`), so a revoked
/// job was re-adopted and a retired host kept its units while every component test was green. The rule is on two things: the names
/// (a class called `Unwired*` or `NoOp*`) and the shape (a method of a class that implements a seam of the agent whose body calls
/// nothing but `Result.success`, `Unit.unit` and `Option.none` and reads no field: it can only answer yes). A seam that is not yet
/// implemented is a failing one (it names what is pending); it is never a quiet success. The shape check does not see a lambda
/// handed out as a seam (an `invokedynamic`), which is why the AgentMain-level test pins the behaviour as well.
///
/// The one stand-in that is allowed is the one that fails by naming what it waits for: `adapter.PendingUnitStop` (WP8's identity-checked
/// stop; a plain stop would trust the unit's name alone). A second one is a decision, not a drift (C-V211-SPLIT): the set of agent main
/// classes that stand in for a pending seam (a top-level `Pending*` class, or a seam implementation each of whose seam methods only
/// builds an `AgentError.Pending` failure: it calls nothing else and reads no field) equals exactly that one class, so adding a stand-in
/// turns the rule red until the test names it.
@AnalyzeClasses(packages = "org.pragmatica.temper.v2.agent", importOptions = ImportOption.DoNotIncludeTests.class)
class NoUnwiredSeamsArchTest {
    private static final String AGENT = "org.pragmatica.temper.v2.agent.";
    private static final Set<String> PENDING_STAND_INS = Set.of(AGENT + "adapter.PendingUnitStop");
    private static final Set<String> BUILDS_A_FAILURE = Set.of(AGENT + "entry.AgentError$Pending", AGENT + "entry.AgentError", "org.pragmatica.lang.Cause");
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

    static List<String> standIns(JavaClasses classes) {
        return classes.stream()
                      .filter(type -> !type.isInterface())
                      .filter(type -> pendingName(type) || pendingShape(type))
                      .map(JavaClass::getName)
                      .sorted()
                      .toList();
    }

    private static boolean pendingName(JavaClass type) {
        return type.getEnclosingClass().isEmpty() && type.getSimpleName().startsWith("Pending");
    }

    private static boolean pendingShape(JavaClass type) {
        var seamMethods = type.getMethods().stream().filter(NoUnwiredSeamsArchTest::implementsSeam).toList();

        return !seamMethods.isEmpty() && seamMethods.stream().allMatch(NoUnwiredSeamsArchTest::onlyFailsPending);
    }

    private static boolean onlyFailsPending(JavaMethod method) {
        var calls = method.getCallsFromSelf();

        return method.getFieldAccesses().isEmpty()
               && calls.stream().anyMatch(call -> call.getTargetOwner().getName().equals(AGENT + "entry.AgentError$Pending") && call.getName().equals("pending"))
               && calls.stream().allMatch(NoUnwiredSeamsArchTest::buildsTheFailure);
    }

    private static boolean buildsTheFailure(JavaCall<?> call) {
        var owner = call.getTargetOwner().getName();

        return BUILDS_A_FAILURE.contains(owner) || owner.equals("java.lang.String") || owner.equals("java.lang.StringBuilder")
               || owner.equals("org.pragmatica.temper.v2.protocol.record.TicketId");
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
    static void theStandInsForAPendingSeam_areExactlyPendingUnitStop(JavaClasses classes) {
        assertThat(standIns(classes)).containsExactlyInAnyOrderElementsOf(PENDING_STAND_INS);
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

    /// Instrument check: the stand-in rule flags a `Pending*` class and a seam whose only method fails pending, and passes a seam that
    /// delegates, so a green rule over the real classes is a finding.
    @ArchTest
    static void theStandInRule_flagsTheTwoShapes_andOnlyThem(JavaClasses classes) {
        var control = new ClassFileImporter().importClasses(PendingNamedFixture.class,
                                                            PendingShapeFixture.class,
                                                            NoOpSeamFixture.class,
                                                            PendingUnitStop.class,
                                                            JobBookWriter.class,
                                                            HostExtras.class);

        assertThat(standIns(control)).containsExactlyInAnyOrder(PendingNamedFixture.class.getName(),
                                                                PendingShapeFixture.class.getName(),
                                                                PendingUnitStop.class.getName());
    }
}
