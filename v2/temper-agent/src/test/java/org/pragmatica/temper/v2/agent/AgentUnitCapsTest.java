package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-439 (#439): the non-heap bound temper-terms pins for the agent (`AGENT_NON_HEAP_MIB`) is the sum of shares; three of them (metaspace, code cache, direct) are hard JVM caps and hold only while the unit sets them, the thread share is a stated assumption (128 threads) and the rest are budgets the JVM does not enforce. The unit's JVM flags must be those
/// shares: Serial GC named, `-XX:MaxMetaspaceSize`, `-XX:ReservedCodeCacheSize`, `-XX:MaxDirectMemorySize` and `-Xss` present and equal to the table, and `MALLOC_ARENA_MAX` set. Drop a cap, or move a
/// figure on one side only, and this goes red.
class AgentUnitCapsTest {
    private static final Pattern SHARE = Pattern.compile("\"(\\w+)\": (\\d+)");

    private static List<String> unit() throws Exception {
        return Files.readAllLines(Path.of("..", "..", "ops", "v2", "agent", "temper-agent.service"));
    }

    private static String execStart() throws Exception {
        return unit().stream().filter(line -> line.startsWith("ExecStart=")).findFirst().orElseThrow();
    }

    /// The share, in MiB, the program's table gives `name`.
    private static long share(String name) throws Exception {
        var program = Files.readString(Path.of(System.getProperty("temper.terms.script")));
        var table = program.lines().filter(line -> line.startsWith("AGENT_NON_HEAP_MIB = ")).findFirst().orElseThrow();
        var matcher = SHARE.matcher(table);

        while (matcher.find()) {
            if (matcher.group(1).equals(name)) {
                return Long.parseLong(matcher.group(2));
            }
        }
        throw new AssertionError("no share named " + name + " in " + table);
    }

    @Test
    void theJvmCapsAreTheSharesOfTheNonHeapBound() throws Exception {
        var exec = execStart();

        assertThat(exec).contains(" -XX:+UseSerialGC ");
        assertThat(exec).contains(" -XX:MaxMetaspaceSize=" + share("metaspace") + "m ");
        assertThat(exec).contains(" -XX:ReservedCodeCacheSize=" + share("code_cache") + "m ");
        assertThat(exec).contains(" -XX:MaxDirectMemorySize=" + share("direct") + "m ");
        assertThat(exec).contains(" -Xss512k ");
        assertThat(share("thread_stacks")).as("128 threads of 512 KiB").isEqualTo(128 * 512 / 1024);
    }

    @Test
    void glibcMallocArenasAreBounded() throws Exception {
        assertThat(unit()).contains("Environment=MALLOC_ARENA_MAX=2");
    }
}
