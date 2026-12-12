package org.pragmatica.temper.v2.terms;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/// `overlap` (C17) is the one optional term: exit 84 with nothing printed is "not measured yet" and reads as `none` (the
/// reserve guard's upper bound); a value reads as `some`; every other outcome is a failure naming the command, never `none`.
class OverlapReadTest {
    @Test
    void aValue_readsAsSome() {
        var fake = FakeTerms.shared();

        fake.behaves(0, "1234567890\n");

        assertThat(fake.client().overlap().unwrap()).isEqualTo(Option.some(new Bytes(1234567890L)));
        assertThat(fake.lastArguments()).isEqualTo("get overlap");
    }

    @Test
    void zero_readsAsSomeZero_notNone() {
        var fake = FakeTerms.shared();

        fake.behaves(0, "0\n");

        assertThat(fake.client().overlap().unwrap()).isEqualTo(Option.some(new Bytes(0L)));
    }

    @Test
    void exit84WithNothingPrinted_readsAsNone() {
        var fake = FakeTerms.shared();

        fake.behaves(84, "");

        assertThat(fake.client().overlap().unwrap()).isEqualTo(Option.none());
    }

    @Test
    void exit84WithSomethingPrinted_isAFailure_notNone() {
        var fake = FakeTerms.shared();

        fake.behaves(84, "5\n");

        assertThat(fake.client().overlap().isFailure()).isTrue();
    }

    @Test
    void aRefusal_isAFailureNamingTheCommand_notNone() {
        var fake = FakeTerms.shared();

        fake.behaves(83, "");

        var result = fake.client().overlap();

        assertThat(result.isFailure()).isTrue();
        result.onSuccess(value -> fail("read as " + value))
              .onFailure(cause -> assertThat(cause.message()).contains("get overlap").contains("83"));
    }

    @Test
    void malformedOutput_isAFailure_notNone() {
        var fake = FakeTerms.shared();

        fake.behaves(0, "-5\n");

        assertThat(fake.client().overlap().isFailure()).isTrue();
    }

    @Test
    void emptyOutputOnExit0_isAFailure_notNone() {
        var fake = FakeTerms.shared();

        fake.behaves(0, "");

        assertThat(fake.client().overlap().isFailure()).isTrue();
    }
}
