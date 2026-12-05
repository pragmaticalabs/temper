package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.archfixtures.CallsClient;
import org.pragmatica.temper.archfixtures.CallsMeminfoReader;
import org.pragmatica.temper.archfixtures.CallsTheCaller;
import org.pragmatica.temper.archfixtures.Clean;
import org.pragmatica.temper.archfixtures.ConcatsTomlPath;
import org.pragmatica.temper.archfixtures.ExecsProgram;
import org.pragmatica.temper.archfixtures.HashesSomethingElse;
import org.pragmatica.temper.archfixtures.HashesTermsFile;
import org.pragmatica.temper.archfixtures.HashesTomlUnderTerms;
import org.pragmatica.temper.archfixtures.NamesMeminfo;
import org.pragmatica.temper.archfixtures.NamesMeminfoOnceInInitializer;
import org.pragmatica.temper.archfixtures.NamesMeminfoTwiceInInitializer;
import org.pragmatica.temper.archfixtures.NamesTermsPath;
import org.pragmatica.temper.archfixtures.ReadsMeminfo;
import org.pragmatica.temper.archfixtures.RuntimeExecsProgram;
import org.pragmatica.temper.v2.agent.fixture.AgentMarker;
import org.pragmatica.temper.v2.arch.TermsGate.Policy;
import org.pragmatica.temper.v2.terms.SplitPackageExecsProgram;
import org.pragmatica.temper.v2.terms.SplitPackageReadsMeminfo;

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
        return Policy.policy(Set.of(), List.of(), Set.of(), true);
    }

    private static Policy listing(Set<String> pinned, List<String> entries, Set<String> ceiling, boolean staleIsRed) {
        return Policy.policy(pinned, entries, ceiling, staleIsRed);
    }

    @Test
    void aCleanClass_isGreen() {
        assertThat(TermsGate.violations(classes(Clean.class), nothingAllowed())).isEmpty();
    }

    // ---- the exemption names the client module's classes, not the package

    @Test
    void aClassOfAnotherModule_inTheClientsPackage_thatExecsTheProgram_isRed() {
        assertThat(TermsGate.violations(classes(SplitPackageExecsProgram.class), nothingAllowed())).anyMatch(text -> text.startsWith("PROGRAM"))
                                                                                                    .anyMatch(text -> text.contains("SplitPackageExecsProgram"));
    }

    @Test
    void aClassOfAnotherModule_inTheClientsPackage_thatReadsMeminfo_isRed() {
        assertThat(TermsGate.violations(classes(SplitPackageReadsMeminfo.class), nothingAllowed())).anyMatch(text -> text.startsWith("MEMINFO"))
                                                                                                    .anyMatch(text -> text.contains("SplitPackageReadsMeminfo"));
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
        var policy = Policy.policy(Set.of(CallsClient.class.getName()), List.of(), Set.of(), true);

        assertThat(TermsGate.violations(classes(CallsClient.class), policy)).isEmpty();
    }

    @Test
    void aPinnedClassThatIsNotAnalysed_isRed() {
        var policy = Policy.policy(Set.of("org.pragmatica.temper.v2.agent.Poll"), List.of(), Set.of(), true);

        assertThat(TermsGate.violations(classes(Clean.class), policy)).singleElement().asString().startsWith("STALE-PIN");
    }

    @Test
    void pinningOneClass_doesNotPinAnother() {
        var policy = Policy.policy(Set.of(Clean.class.getName()), List.of(), Set.of(), true);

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
        var policy = Policy.policy(Set.of(ExecsProgram.class.getName()), List.of(), Set.of(), true);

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

    // ---- HASH (C-WP9-TERMS E4): `temper-terms sha256` is the only terms hasher

    @Test
    void hashingTheTermsFile_isRedAsHash_notOnlyAsPath() {
        assertThat(TermsGate.violations(classes(HashesTermsFile.class), nothingAllowed())).anyMatch(text -> text.startsWith("HASH"))
                                                                                            .anyMatch(text -> text.contains("HashesTermsFile"));
    }

    @Test
    void hashingATermsTomlBuiltByConcatenation_isRedAsHash() {
        assertThat(TermsGate.violations(classes(HashesTomlUnderTerms.class), nothingAllowed())).anyMatch(text -> text.startsWith("HASH"))
                                                                                                .anyMatch(text -> text.contains("HashesTomlUnderTerms"));
    }

    @Test
    void hashingSomethingElse_isGreen_theLedgerMd5IsNotTouched() {
        assertThat(TermsGate.violations(classes(HashesSomethingElse.class), nothingAllowed())).isEmpty();
    }

    @Test
    void aPinnedClass_isStillRedWhenItHashesTheTermsFile() {
        var policy = Policy.policy(Set.of(HashesTermsFile.class.getName()), List.of(), Set.of(), true);

        assertThat(TermsGate.violations(classes(HashesTermsFile.class), policy)).anyMatch(text -> text.startsWith("HASH"));
    }

    @Test
    void namingATermsPathWithoutHashing_isRedAsPathOnly() {
        assertThat(TermsGate.violations(classes(NamesTermsPath.class), nothingAllowed())).noneMatch(text -> text.startsWith("HASH"));
    }

    // ---- MEMINFO and its ratcheted exception list

    @Test
    void anUnlistedMeminfoSite_isRed_inAFieldAndInAMethod() {
        assertThat(TermsGate.violations(classes(NamesMeminfo.class), nothingAllowed())).singleElement().asString().startsWith("MEMINFO " + FIXTURES + "NamesMeminfo.java:MEMINFO ");
        assertThat(TermsGate.violations(classes(ReadsMeminfo.class), nothingAllowed())).singleElement().asString().startsWith("MEMINFO " + FIXTURES + "ReadsMeminfo.java:path ");
    }

    private static final String MEMINFO_SITE = FIXTURES + "NamesMeminfo.java:MEMINFO";
    private static final String READER_SITE = FIXTURES + "ReadsMeminfo.java:path";
    private static final String CALLER_SITE = FIXTURES + "CallsMeminfoReader.java:read";

    @Test
    void aListedSite_inTheCeiling_isGreen() {
        var policy = listing(Set.of(), List.of(MEMINFO_SITE), Set.of(MEMINFO_SITE), true);

        assertThat(TermsGate.violations(classes(NamesMeminfo.class), policy)).isEmpty();
    }

    @Test
    void aMethodThatDirectlyCallsAReader_isASite_unlessListed() {
        var all = classes(ReadsMeminfo.class, CallsMeminfoReader.class);

        assertThat(TermsGate.violations(all, listing(Set.of(), List.of(READER_SITE), Set.of(READER_SITE), true))).singleElement().asString().startsWith("MEMINFO " + CALLER_SITE + " ");
        assertThat(TermsGate.violations(all, listing(Set.of(), List.of(READER_SITE, CALLER_SITE), Set.of(READER_SITE, CALLER_SITE), true))).isEmpty();
    }

    @Test
    void aCallerOfACaller_isNotASite_oneHopOnly() {
        var all = classes(ReadsMeminfo.class, CallsMeminfoReader.class, CallsTheCaller.class);
        var listed = List.of(READER_SITE, CALLER_SITE);

        assertThat(TermsGate.violations(all, listing(Set.of(), listed, Set.copyOf(listed), true))).isEmpty();
    }

    @Test
    void anAbsentCeilingEntry_isGreenWhileStaleIsOff_andRedOnce() {
        var entry = FIXTURES + "Gone.java:MEMINFO";

        assertThat(TermsGate.violations(classes(Clean.class), listing(Set.of(), List.of(entry), Set.of(entry), false))).isEmpty();
        assertThat(TermsGate.violations(classes(Clean.class), listing(Set.of(), List.of(entry), Set.of(entry), true))).singleElement().asString().startsWith("STALE-EXCEPTION entry " + entry);
    }

    @Test
    void anEntryBeyondTheCeiling_isRed_evenForARealSite() {
        var policy = listing(Set.of(), List.of(MEMINFO_SITE), Set.of(), true);

        assertThat(TermsGate.violations(classes(NamesMeminfo.class), policy)).singleElement().asString().startsWith("CEILING entry " + MEMINFO_SITE).contains("can only shrink");
    }

    @Test
    void aCeilingEntryMissingFromTheList_isRed_becauseSlackIsRoomToAdd() {
        var policy = listing(Set.of(), List.of(), Set.of(MEMINFO_SITE), false);

        assertThat(TermsGate.violations(classes(Clean.class), policy)).singleElement().asString().startsWith("CEILING-SLACK ceiling entry " + MEMINFO_SITE);
    }

    @Test
    void aSwappedEntry_isRed_sameSizeIsNotTheSameCeiling() {
        var policy = listing(Set.of(), List.of(FIXTURES + "Other.java:MEMINFO"), Set.of(MEMINFO_SITE), false);

        assertThat(TermsGate.violations(classes(Clean.class), policy)).anyMatch(text -> text.startsWith("CEILING entry")).anyMatch(text -> text.startsWith("CEILING-SLACK"));
    }

    @Test
    void aMalformedOrDuplicateEntry_isRed() {
        var malformed = listing(Set.of(), List.of("NamesMeminfo"), Set.of("NamesMeminfo"), false);
        var duplicate = listing(Set.of(), List.of(MEMINFO_SITE, MEMINFO_SITE), Set.of(MEMINFO_SITE), true);

        assertThat(TermsGate.violations(classes(Clean.class), malformed)).anyMatch(text -> text.startsWith("EXCEPTION-MALFORMED"));
        assertThat(TermsGate.violations(classes(NamesMeminfo.class), duplicate)).anyMatch(text -> text.startsWith("EXCEPTION-DUPLICATE"));
    }

    @Test
    void agentPresent_isTrueOnlyWhenAnAgentPackageClassIsAnalysed() {
        assertThat(TermsGate.agentPresent(classes(AgentMarker.class))).isTrue();
        assertThat(TermsGate.agentPresent(classes(Clean.class))).isFalse();
    }

    @Test
    void theCommittedCeiling_isTheOneC_AG4_T1Site() {
        assertThat(TermsGate.committedCeiling()).containsExactly("org/pragmatica/temper/v2/agent/seam/HostPath.java:<clinit>");
    }

    @Test
    void meminfoLoads_countsEachNamingInTheStaticInitializer() {
        var once = classes(NamesMeminfoOnceInInitializer.class);
        var twice = classes(NamesMeminfoTwiceInInitializer.class);

        assertThat(TermsGate.meminfoLoads(once, NamesMeminfoOnceInInitializer.class.getName(), "<clinit>")).isEqualTo(1);
        assertThat(TermsGate.meminfoLoads(twice, NamesMeminfoTwiceInInitializer.class.getName(), "<clinit>")).isEqualTo(2);
    }
}
