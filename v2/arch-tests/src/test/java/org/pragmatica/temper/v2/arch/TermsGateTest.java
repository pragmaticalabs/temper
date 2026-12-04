package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.archfixtures.CallsClient;
import org.pragmatica.temper.archfixtures.Clean;
import org.pragmatica.temper.archfixtures.ConcatsTomlPath;
import org.pragmatica.temper.archfixtures.ExecsProgram;
import org.pragmatica.temper.archfixtures.NamesMeminfo;
import org.pragmatica.temper.archfixtures.NamesTermsPath;
import org.pragmatica.temper.archfixtures.ReadsMeminfo;
import org.pragmatica.temper.archfixtures.RuntimeExecsProgram;
import org.pragmatica.temper.v2.arch.TermsGate.Policy;

import static org.assertj.core.api.Assertions.assertThat;

/// The gate's failure inputs, run on fixture classes outside the real set: each planted violation must produce its own
/// violation (RED for the real test), the control and the controlled variants none. A gate that cannot go red proves nothing
/// about the real set staying green.
class TermsGateTest {
    private static final String FIXTURES = "org/pragmatica/temper/archfixtures/";

    private static JavaClasses classes(Class<?>... types) {
        return new ClassFileImporter().importClasses(types);
    }

    private static Policy nothingAllowed() {
        return Policy.policy(Set.of(), List.of(), 0);
    }

    @Test
    void aCleanClass_isGreen() {
        assertThat(TermsGate.violations(classes(Clean.class), nothingAllowed())).isEmpty();
    }

    // ---- ACCESS and the pinned set

    @Test
    void aClassOutsideThePinnedSet_thatCallsTheClient_isRed() {
        assertThat(TermsGate.violations(classes(CallsClient.class), nothingAllowed())).isNotEmpty()
                                                                                       .allMatch(text -> text.startsWith("ACCESS"))
                                                                                       .anyMatch(text -> text.contains(CallsClient.class.getName()));
    }

    @Test
    void aPinnedClass_thatCallsTheClient_isGreen() {
        var policy = Policy.policy(Set.of(CallsClient.class.getName()), List.of(), 0);

        assertThat(TermsGate.violations(classes(CallsClient.class), policy)).isEmpty();
    }

    @Test
    void aPinnedClassThatIsNotAnalysed_isRed() {
        var policy = Policy.policy(Set.of("org.pragmatica.temper.v2.agent.Poll"), List.of(), 0);

        assertThat(TermsGate.violations(classes(Clean.class), policy)).singleElement().asString().startsWith("STALE-PIN");
    }

    @Test
    void pinningOneClass_doesNotPinAnother() {
        var policy = Policy.policy(Set.of(Clean.class.getName()), List.of(), 0);

        assertThat(TermsGate.violations(classes(CallsClient.class, Clean.class), policy)).isNotEmpty().allMatch(text -> text.startsWith("ACCESS"));
    }

    // ---- PROGRAM

    @Test
    void execOfTheProgramByName_isRed() {
        assertThat(TermsGate.violations(classes(ExecsProgram.class), nothingAllowed())).singleElement()
                                                                                        .asString()
                                                                                        .isEqualTo("PROGRAM " + FIXTURES + "ExecsProgram.java:start names a string the terms client owns");
    }

    @Test
    void runtimeExecOfTheProgramPath_isRed() {
        assertThat(TermsGate.violations(classes(RuntimeExecsProgram.class), nothingAllowed())).singleElement().asString().startsWith("PROGRAM");
    }

    @Test
    void aPinnedClass_isStillRedWhenItNamesTheProgram() {
        var policy = Policy.policy(Set.of(ExecsProgram.class.getName()), List.of(), 0);

        assertThat(TermsGate.violations(classes(ExecsProgram.class), policy)).singleElement().asString().startsWith("PROGRAM");
    }

    // ---- PATH

    @Test
    void namingTheTermsDirectory_isRed() {
        assertThat(TermsGate.violations(classes(NamesTermsPath.class), nothingAllowed())).singleElement()
                                                                                          .asString()
                                                                                          .isEqualTo("PATH " + FIXTURES + "NamesTermsPath.java:TERMS names a string the terms client owns");
    }

    @Test
    void buildingTermsHostToml_isRed() {
        assertThat(TermsGate.violations(classes(ConcatsTomlPath.class), nothingAllowed())).singleElement()
                                                                                           .asString()
                                                                                           .isEqualTo("PATH " + FIXTURES + "ConcatsTomlPath.java:path names a string the terms client owns");
    }

    // ---- MEMINFO and its ratcheted exception list

    @Test
    void anUnlistedMeminfoSite_isRed_inAFieldAndInAMethod() {
        assertThat(TermsGate.violations(classes(NamesMeminfo.class), nothingAllowed())).singleElement().asString().startsWith("MEMINFO " + FIXTURES + "NamesMeminfo.java:MEMINFO ");
        assertThat(TermsGate.violations(classes(ReadsMeminfo.class), nothingAllowed())).singleElement().asString().startsWith("MEMINFO " + FIXTURES + "ReadsMeminfo.java:path ");
    }

    @Test
    void aListedSite_withMatchingCeiling_isGreen() {
        var policy = Policy.policy(Set.of(), List.of(FIXTURES + "NamesMeminfo.java:MEMINFO"), 1);

        assertThat(TermsGate.violations(classes(NamesMeminfo.class), policy)).isEmpty();
    }

    @Test
    void aStaleEntry_isRed() {
        var policy = Policy.policy(Set.of(), List.of(FIXTURES + "Gone.java:MEMINFO"), 1);

        assertThat(TermsGate.violations(classes(Clean.class), policy)).singleElement().asString().startsWith("STALE-EXCEPTION entry " + FIXTURES + "Gone.java:MEMINFO");
    }

    @Test
    void anEntryAddedAboveTheCeiling_isRed_evenForARealSite() {
        var policy = Policy.policy(Set.of(), List.of(FIXTURES + "NamesMeminfo.java:MEMINFO"), 0);

        assertThat(TermsGate.violations(classes(NamesMeminfo.class), policy)).singleElement().asString().startsWith("CEILING ").contains("can only shrink");
    }

    @Test
    void aCeilingAboveTheList_isRed_becauseSlackIsRoomToAdd() {
        var policy = Policy.policy(Set.of(), List.of(), 1);

        assertThat(TermsGate.violations(classes(Clean.class), policy)).singleElement().asString().startsWith("CEILING-SLACK");
    }

    @Test
    void aMalformedOrDuplicateEntry_isRed() {
        var malformed = Policy.policy(Set.of(), List.of("NamesMeminfo"), 1);
        var duplicate = Policy.policy(Set.of(), List.of(FIXTURES + "NamesMeminfo.java:MEMINFO", FIXTURES + "NamesMeminfo.java:MEMINFO"), 2);

        assertThat(TermsGate.violations(classes(Clean.class), malformed)).anyMatch(text -> text.startsWith("EXCEPTION-MALFORMED"));
        assertThat(TermsGate.violations(classes(NamesMeminfo.class), duplicate)).anyMatch(text -> text.startsWith("EXCEPTION-DUPLICATE"));
    }

    @Test
    void theCommittedCeiling_isZeroOnMain() {
        assertThat(TermsGate.committedCeiling()).isZero();
    }
}
