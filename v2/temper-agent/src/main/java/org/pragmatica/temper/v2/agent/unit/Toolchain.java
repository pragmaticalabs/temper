package org.pragmatica.temper.v2.agent.unit;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The job unit's toolchain (#330), parsed from the ONE definition `ops/v2/provision/toolchain`, which `temper-provision` installs from and this
/// module packs as the resource `toolchain` (read by `adapter.ToolchainFile`): the provisioner and the unit cannot name two Mavens or two Javas. The unit gets
/// `JAVA_HOME` and a `PATH` that lists the JDK's and Maven's `bin` first, then the standard locations (git, and the coreutils `job.sh` calls, are the host's).
/// A definition without its `root`, `maven` or `java` line, is a failure, never a guessed path.
public sealed interface Toolchain {
    /// The standard locations behind the toolchain's own `bin` directories.
    String STANDARD = "/usr/local/bin:/usr/bin:/bin";

    /// The assignments the definition `text` yields.
    static Result<List<String>> parse(String text) {
        var rows = text.lines()
                       .map(String::strip)
                       .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                       .map(line -> line.split("\\s+"))
                       .filter(parts -> parts.length >= 2)
                       .collect(Collectors.toMap(parts -> parts[0],
                                                 Function.identity(),
                                                 (first, _) -> first));

        return Result.all(entry(rows, "root"), entry(rows, "maven"), entry(rows, "java")).map(Toolchain::assignments);
    }

    private static List<String> assignments(String root, String maven, String java) {
        var home = root + "/" + java;

        return List.of("JAVA_HOME=" + home, "PATH=" + home + "/bin:" + root + "/" + maven + "/bin:" + STANDARD);
    }

    private static Result<String> entry(Map<String, String[]> rows, String kind) {
        return rows.containsKey(kind)
               ? Result.success(rows.get(kind) [1])
               : Causes.cause("toolchain definition has no `" + kind + "` line").result();
    }

    record unused() implements Toolchain {}
}
