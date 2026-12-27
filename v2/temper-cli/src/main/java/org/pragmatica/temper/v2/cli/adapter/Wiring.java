package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.function.Function;

import org.pragmatica.temper.v2.cli.prove.adapter.ProveSources;
import org.pragmatica.temper.v2.cli.prove.ProofSources;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.Env;
import org.pragmatica.temper.v2.cli.Fallback;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.ResultSink;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;

import com.sun.security.auth.module.UnixSystem;

import static org.pragmatica.lang.Unit.unit;


/// The production environment of the verbs: the controller client from the url and key in `$HOME/.config/temper/controller`
/// (`ControllerFile`, C-V2-KEY #300), the system clock, the real sleeper, the real parent and the result file. The environment
/// supplies only `HOME`: `TEMPER_URL` or `TEMPER_KEY` set, even empty, is refused as usage (30) naming the variable and never
/// its value. MARKED GUESS (the ruling's default proposal): the variables are refused, not a fallback and not an override, so a
/// key cannot leak back into lane environments by "still working" there. Usage (30), not auth: the credential is not at fault,
/// the caller's environment is, and the caller fixes it by unsetting the variable. The request timeout is 30 s, one bounded
/// read per poll (D:1415).
public sealed interface Wiring {
    Duration READ_TIMEOUT = Duration.ofSeconds(30);
    ResultSink RESULTS = (path, result) -> ResultFile.write(Path.of(path), result);
    List<String> REFUSED_VARIABLES = List.of("TEMPER_URL", "TEMPER_KEY");

    static Result<Env> environment(Function<String, String> variables) {
        return environment(variables, new UnixSystem().getUid());
    }

    /// The same with the uid the file must be owned by given (the production one is the process's own).
    static Result<Env> environment(Function<String, String> variables, long uid) {
        return noKeyVariables(variables).flatMap(_ -> home(variables))
                             .flatMap(home -> ControllerFile.read(home.resolve(ControllerFile.RELATIVE),
                                                                  uid))
                             .map(file -> wired(file.link(),
                                                file.key()));
    }

    private static Result<Unit> noKeyVariables(Function<String, String> variables) {
        return REFUSED_VARIABLES.stream()
                                .filter(name -> variables.apply(name) != null)
                                .findFirst()
                                .map(name -> Refusal.usage(name
                                                          + " is set; the CLI reads the controller url and key only from $HOME/" + ControllerFile.RELATIVE
                                                          + ", unset " + name).<Unit> result())
                                .orElseGet(() -> Result.success(unit()));
    }

    private static Result<Path> home(Function<String, String> variables) {
        return Option.option(variables.apply("HOME"))
                     .filter(value -> !value.isBlank())
                     .map(Path::of)
                     .toResult(Refusal.usage("HOME is not set, so $HOME/" + ControllerFile.RELATIVE + " cannot be found"));
    }

    private static Env wired(ControllerLink link, String key) {
        var client = ControllerClient.controllerClient(link, key, READ_TIMEOUT);

        return Env.env(client,
                       client,
                       InstantSource.system(),
                       ThreadSleeper.REAL,
                       ProcessParents.CURRENT,
                       RESULTS,
                       GitSources.GIT,
                       ProtocolSubmitCodec.PROTOCOL)
                  .withProgress(Wiring::said)
                  .withFiles(DiskReportFiles.DISK)
                  .withBuilders(ControllerBuilders.controllerBuilders(link, client));
    }

    /// Standard error, so that standard output stays the answer.
    private static Unit said(String line) {
        System.err.println(line);

        return Unit.unit();
    }

    /// What `prove` reads a repository through; one minute for each shard of a splitter (a guess).
    static ProofSources proofs() {
        return ProveSources.proveSources(Duration.ofSeconds(60));
    }

    /// What a `wait` with no environment leaves its result file with: the same file writer, the system clock.
    static Fallback fallback() {
        return Fallback.fallback(RESULTS, InstantSource.system());
    }

    record unused() implements Wiring {}
}
