package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.protocol.record.Exit;

import static org.assertj.core.api.Assertions.assertThat;

/// AD5's `stopped(signal)`: a signal is `SIG` followed by at least one upper-case letter or digit; nothing else is a name.
class SignalNameTest {
    @ParameterizedTest
    @ValueSource(strings = {"SIGKILL", "SIGTERM", "SIGHUP", "SIG9", "SIGRTMIN1"})
    void aSignalName_isAccepted(String name) {
        assertThat(Exit.Stopped.stopped(name).unwrap().signal()).isEqualTo(name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SIG", "sigkill", "SIGkill", "KILL", "", "SIG KILL", "SIGKILL\n", "9"})
    void notASignalName_isRefused(String name) {
        assertThat(Exit.Stopped.stopped(name).isFailure()).as("'" + name + "'").isTrue();
    }
}
