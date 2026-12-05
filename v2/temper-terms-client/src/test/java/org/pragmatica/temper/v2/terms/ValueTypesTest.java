package org.pragmatica.temper.v2.terms;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The value types hold what the client reads: non-negative integers. A negative cannot be constructed by any way in.
class ValueTypesTest {
    @Test
    void factories_refuseANegative() {
        assertThat(Bytes.bytes(-1).isFailure()).isTrue();
        assertThat(Ppm.ppm(-1).isFailure()).isTrue();
        assertThat(Count.count(-1).isFailure()).isTrue();
    }

    @Test
    void factories_acceptZeroAndTheLargestLong() {
        assertThat(Bytes.bytes(0).isSuccess()).isTrue();
        assertThat(Ppm.ppm(0).isSuccess()).isTrue();
        assertThat(Count.count(Long.MAX_VALUE).isSuccess()).isTrue();
    }

    @Test
    void canonicalConstructors_refuseANegativeToo() {
        assertThatThrownBy(() -> new Bytes(-1)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new Ppm(-1)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new Count(-1)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void aValue_isWhatWasParsed() {
        Result<Bytes> bytes = Bytes.bytes(64L * 1024 * 1024 * 1024);

        bytes.onSuccess(value -> assertThat(value.value()).isEqualTo(68_719_476_736L));
    }
}
