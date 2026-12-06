package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.io.FileOps;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.manifest.ManifestSpec;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.pragmatica.lang.Result.success;


/// The effective-POM step's product (m1-design §2.1), READ here and never produced: the agent runs no source-supplied code (C-S4H-GC-POM item 2), so `mvn help:effective-pom` runs in the confined unit
/// (`job.sh --phase run`, the planner's `pomArgs` handed over as `--pom-arg` tokens) and leaves two files: its exit in `<out>/pom-exit` and the XML at the `-Doutput=` path the argv names, `${ws}` replaced by
/// the workspace. A step that never ran (no `pom-exit`), a non-zero exit (`manifest: effective-pom rc=<n>`) or an output that was not written is a failure, never an empty manifest (G13).
sealed interface PomProbe {
    String WORKSPACE = "${ws}";
    String OUTPUT = "-Doutput=";
    String EXIT = "pom-exit";

    static Result<byte[]> read(Path workspace, Path out, ManifestSpec spec) {
        var argv = spec.pomArgs().stream().map(arg -> arg.replace(WORKSPACE, workspace.toString())).toList();

        return outputOf(argv).flatMap(output -> exitOf(out).flatMap(PomProbe::succeeded)
                                                      .flatMap(_ -> FileOps.readBytes(output)));
    }

    private static Result<Path> outputOf(List<String> argv) {
        return Option.from(argv.stream().filter(arg -> arg.startsWith(OUTPUT)).findFirst())
                     .map(arg -> Path.of(arg.replace(OUTPUT, "")))
                     .toResult(Causes.cause("manifest: effective-pom step names no " + OUTPUT));
    }

    private static Result<Long> exitOf(Path out) {
        return FileOps.readBytes(out.resolve(EXIT))
                      .mapError(origin -> Causes.cause("manifest: effective-pom step did not run: no " + EXIT,
                                                       Option.some(origin)))
                      .flatMap(bytes -> HostText.number(EXIT,
                                                        new String(bytes, StandardCharsets.UTF_8).trim()));
    }

    private static Result<Long> succeeded(long exit) {
        return exit == 0
               ? success(exit)
               : Causes.cause("manifest: effective-pom rc=" + exit).result();
    }

    record unused() implements PomProbe {}
}
