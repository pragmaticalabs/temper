package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.function.Function;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.Env;
import org.pragmatica.temper.v2.cli.Fallback;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.ResultSink;


/// The production environment of the verbs: the controller client from `TEMPER_URL` and `TEMPER_KEY`, the system clock, the
/// real sleeper, the real parent and the result file. MARKED GUESS: the configuration is two environment variables (the
/// design fixes no place); a missing url is usage (30), a missing key is auth (31). The request timeout is 30 s, one bounded
/// read per poll (D:1415).
public sealed interface Wiring {
    Duration READ_TIMEOUT = Duration.ofSeconds(30);
    ResultSink RESULTS = (path, result) -> ResultFile.write(Path.of(path), result);

    static Result<Env> environment(Function<String, String> variables) {
        return named(variables, "TEMPER_URL", Refusal::usage).flatMap(url -> withKey(variables, url));
    }

    /// RED STUB (C-V2-KEY): the uid seam the tests compile against; the implementation follows.
    static Result<Env> environment(Function<String, String> variables, long uid) {
        return environment(variables);
    }

    /// The url is known, the key is next: failures are taken one at a time, so the failure is the `Refusal` itself (a
    /// collected pair would hide its exit code inside a composite cause).
    private static Result<Env> withKey(Function<String, String> variables, String url) {
        return named(variables, "TEMPER_KEY", Refusal::auth).map(key -> wired(url, key));
    }

    private static Env wired(String url, String key) {
        var client = ControllerClient.controllerClient(url, key, READ_TIMEOUT);

        return Env.env(client,
                       client,
                       InstantSource.system(),
                       ThreadSleeper.REAL,
                       ProcessParents.CURRENT,
                       RESULTS,
                       GitSources.GIT,
                       ProtocolSubmitCodec.PROTOCOL);
    }

    /// What a `wait` with no environment leaves its result file with: the same file writer, the system clock.
    static Fallback fallback() {
        return Fallback.fallback(RESULTS, InstantSource.system());
    }

    private static Result<String> named(Function<String, String> variables,
                                        String name,
                                        Function<String, Refusal> refusal) {
        return Option.option(variables.apply(name))
                     .filter(value -> !value.isBlank())
                     .toResult(refusal.apply(name + " is not set"));
    }

    record unused() implements Wiring {}
}
