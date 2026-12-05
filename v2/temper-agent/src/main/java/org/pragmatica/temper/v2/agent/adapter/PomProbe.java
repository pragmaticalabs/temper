package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.io.FileOps;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.manifest.ManifestSpec;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;

import static org.pragmatica.lang.Result.success;


/// The effective-POM step (m1-design §2.1) through the command seam: the planner's `pomArgv` with `${ws}` replaced by the
/// workspace, run once; the XML is read from the `-Doutput=` path the argv names, after any output of an earlier attempt is
/// removed. A non-zero exit or an output that was not written is a failure (`manifest: effective-pom rc=<n>`), never an
/// empty manifest (G13).
sealed interface PomProbe {
    String WORKSPACE = "${ws}";
    String OUTPUT = "-Doutput=";

    static Result<byte[]> probe(CommandRunner runner, Path workspace, ManifestSpec spec) {
        var argv = spec.pomArgv().stream().map(arg -> arg.replace(WORKSPACE, workspace.toString())).toList();

        return outputOf(argv).flatMap(output -> cleared(output).flatMap(_ -> runner.run(argv))
                                                       .flatMap(PomProbe::succeeded)
                                                       .flatMap(_ -> FileOps.readBytes(output)));
    }

    private static Result<Path> outputOf(List<String> argv) {
        return Option.from(argv.stream().filter(arg -> arg.startsWith(OUTPUT)).findFirst())
                     .map(arg -> Path.of(arg.replace(OUTPUT, "")))
                     .toResult(Causes.cause("manifest: effective-pom step names no " + OUTPUT));
    }

    private static Result<Boolean> cleared(Path output) {
        return Option.option(output.getParent())
                     .map(FileOps::createDirectories)
                     .or(() -> success(output))
                     .flatMap(_ -> FileOps.deleteIfExists(output));
    }

    private static Result<CommandOutput> succeeded(CommandOutput done) {
        return done.exit() == 0
               ? success(done)
               : Causes.cause("manifest: effective-pom rc=" + done.exit()).result();
    }

    record unused() implements PomProbe {}
}
