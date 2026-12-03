package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

/// Test fixture: a RawSpec of kind build with a valid repo and sha.
final class Raw {
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final long GIB = 1L << 30;

    static RawSpec build(List<String> args, List<String> tests, List<String> its, Option<Integer> memGiB) {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", args, tests, its, memGiB, 1, false, List.of(), false, "host", Option.none());
    }

    static RawSpec build(List<String> args) {
        return build(args, List.of(), List.of(), Option.none());
    }

    static RawSpec mutate(List<String> ids) {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, "mutate", List.of(), List.of(), List.of(), Option.none(), 1, false, ids, false, "host", Option.none());
    }
}
