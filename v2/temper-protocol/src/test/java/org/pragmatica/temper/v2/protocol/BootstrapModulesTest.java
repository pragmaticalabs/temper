package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.BootstrapModules;

import static org.assertj.core.api.Assertions.assertThat;

/// #379, ruling C-379: MODULES is comma-separated relative module paths and nothing else. A flag, a goal, a property, an absolute path, a `..` segment, whitespace and an empty entry are refused, and the refusal names the bad entry.
class BootstrapModulesTest {
    @Test
    void relativeModulePathsAreAccepted() {
        assertThat(BootstrapModules.modules("jbct/jbct-maven-plugin,jbct/slice-processor,core").unwrap())
            .containsExactly("jbct/jbct-maven-plugin", "jbct/slice-processor", "core");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-pl", "-DskipTests", "-x/y", "a/-b", "jbct:check", "org.x:y", "a=b", "-Dx=y", "/abs/path", "..", "../x", "a/../b", "a..b", ".", ".hidden", "a b", " a", "a ", "a\tb", "a\nb", "", "a//b", "a/", "a;b", "a$(x)"})
    void aBadEntryIsRefusedByName(String bad) {
        var refusal = BootstrapModules.modules("good," + bad + ",other");

        assertThat(refusal.isFailure()).as(bad).isTrue();
        String message = refusal.fold(cause -> cause.message(), ok -> "");

        assertThat(message).contains("module '" + bad + "'");
    }

    @Test
    void anEmptyListAndATrailingCommaAreRefused() {
        assertThat(BootstrapModules.modules("").isFailure()).isTrue();
        assertThat(BootstrapModules.modules("a,").isFailure()).isTrue();
        assertThat(BootstrapModules.modules(",a").isFailure()).isTrue();
    }

    @Test
    void aLeadingDashIsRefused() {
        assertThat(BootstrapModules.modules("-pl").isFailure()).isTrue();
        assertThat(BootstrapModules.module("-am").isFailure()).isTrue();
        assertThat(List.of("-am", "--projects=x").stream().map(BootstrapModules::module).allMatch(r -> r.isFailure())).isTrue();
    }
}
