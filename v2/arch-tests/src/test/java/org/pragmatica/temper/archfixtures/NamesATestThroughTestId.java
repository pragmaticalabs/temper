package org.pragmatica.temper.archfixtures;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.mutate.TestId;

/// Control (C-V209-ACCEPT L1): the sanctioned way, a test named from a report's two attributes through `TestId`.
public final class NamesATestThroughTestId {
    public TestId id(String className, String name) {
        return TestId.testId(className, Option.some(name));
    }
}
