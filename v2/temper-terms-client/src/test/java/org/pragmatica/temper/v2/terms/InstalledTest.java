package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.file.Files;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/// `installed()` is the only factory (r4 §1) and runs the absolute artifact path `$HOME/.temper/agent/temper-terms`.
class InstalledTest {
    @TempDir
    Path home;

    @Test
    void installed_runsTheArtifactUnderHome() throws IOException {
        var agent = Files.createDirectories(home.resolve(".temper/agent"));
        var artifact = agent.resolve("temper-terms");

        Files.writeString(artifact, "#!/bin/sh\necho 9\n");
        assertThat(artifact.toFile().setExecutable(true)).isTrue();

        withHome(() -> TermsClient.installed()
                                  .schema()
                                  .onFailure(cause -> fail(cause.message()))
                                  .onSuccess(count -> assertThat(count).isEqualTo(new Count(9))));
    }

    @Test
    void installed_withNoArtifact_failsOnTheCall_notOnTheFactory() {
        withHome(() -> {
            var client = TermsClient.installed();

            assertThat(client.schema().isFailure()).isTrue();
            client.schema().onFailure(cause -> assertThat(cause).isInstanceOf(TermsError.NotRun.class));
        });
    }

    @Test
    void installed_isTheOnlyPublicFactory() {
        var factories = Arrays.stream(TermsClient.class.getDeclaredMethods())
                                        .filter(method -> Modifier.isStatic(method.getModifiers()))
                                        .filter(method -> Modifier.isPublic(method.getModifiers()))
                                        .map(Method::getName)
                                        .toList();

        assertThat(factories).containsExactly("installed");
        assertThat(TermsClient.class.getDeclaredConstructors()).allMatch(constructor -> !Modifier.isPublic(constructor.getModifiers()));
    }

    private void withHome(Runnable body) {
        var saved = System.getProperty("user.home");

        System.setProperty("user.home", home.toString());
        try {
            body.run();
        } finally {
            System.setProperty("user.home", saved);
        }
    }
}
