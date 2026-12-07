package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The failure input of `AgentLaunchesOnlyAllowedProgramsArchTest`, on synthetic classes: a vector headed by `mvn` is red in each of its shapes (fixed arity, varargs with a computed element), a vector headed by
/// an allowed program or by an option is not. A rule that cannot go red on the first input proves nothing about the agent.
class ProgramHeadsTest {
    static final class FixedArity {
        List<String> argv() {
            return List.of("mvn", "-B", "validate");
        }
    }

    static final class Varargs {
        Stream<String> argv(String id) {
            return Stream.of("mvn", "-B", "help:effective-pom", "-Doutput=" + id + ".xml");
        }
    }

    static final class Allowed {
        List<String> argv() {
            return List.of("git", "-C", "x");
        }
    }

    static final class OptionsOnly {
        List<String> options() {
            return List.of("-c", "core.hooksPath=/dev/null");
        }
    }

    static final class NotALiteral {
        List<String> argv(String program) {
            return List.of(program, "-B");
        }
    }

    private static Set<String> outside(Class<?> fixture) {
        return ProgramHeads.outside(ProgramHeads.of(new ClassFileImporter().importClasses(fixture)), AgentLaunchesOnlyAllowedProgramsArchTest.ALLOWED);
    }

    @Test
    void aFixedArityVectorHeadedByMvn_isRed() {
        assertThat(outside(FixedArity.class)).containsExactly("org/pragmatica/temper/v2/arch/ProgramHeadsTest$FixedArity#argv: mvn");
    }

    @Test
    void aVarargsVectorHeadedByMvn_isRed() {
        assertThat(outside(Varargs.class)).containsExactly("org/pragmatica/temper/v2/arch/ProgramHeadsTest$Varargs#argv: mvn");
    }

    @Test
    void aVectorHeadedByAnAllowedProgram_isNotRed() {
        assertThat(outside(Allowed.class)).isEmpty();
    }

    @Test
    void aListOfOptions_isNotAProgram() {
        assertThat(outside(OptionsOnly.class)).isEmpty();
    }

    @Test
    void aHeadThatIsNotALiteral_isNotSeen() {
        assertThat(outside(NotALiteral.class)).isEmpty();
    }
}
