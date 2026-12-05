package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.cli.gate.Gateway;


/// The gateway from the owner's home and environment. The controller's url and key are s5m's (G2): `TEMPER_URL` else `~/.temper/cli/url`,
/// `TEMPER_KEY` else `~/.temper/cli/key`. The repository and its base branch are G4's `~/.temper/cli/gate.properties` (`repo`, `base`); an
/// absent file is v1's values (MARKED GUESS), a present one must name both: a half-read config never picks a default for the missing half.
public sealed interface GateConfig {
    String DEFAULT_REPO = "pragmaticalabs/pragmatica";
    String DEFAULT_BASE = "release-1.0.0-rc6";
    Duration GH_TIMEOUT = Duration.ofSeconds(60);
    Duration CONTROLLER_TIMEOUT = Duration.ofSeconds(30);

    static Result<Gateway> load(Path home, Map<String, String> env) {
        var dir = home.resolve(".temper/cli");

        return Result.all(setting(env,
                                  "TEMPER_URL",
                                  dir.resolve("url")),
                          setting(env,
                                  "TEMPER_KEY",
                                  dir.resolve("key")),
                          target(dir.resolve("gate.properties")))
                     .map((url, key, target) -> Gateway.gateway(target.base(),
                                                                GhGitHub.ghGitHub(target.repo(),
                                                                                  GhProcess.ghProcess(GH_TIMEOUT,
                                                                                                      Map.of())),
                                                                AcceptsHttp.acceptsHttp(url, key, CONTROLLER_TIMEOUT)));
    }

    private static Result<String> setting(Map<String, String> env, String name, Path file) {
        return Option.option(env.get(name))
                     .filter(value -> !value.isBlank())
                     .fold(() -> fromFile(name, file),
                           Result::success);
    }

    private static Result<String> fromFile(String name, Path file) {
        return Files.isRegularFile(file)
               ? Result.lift(e -> Causes.cause("cannot read " + file + ": " + e.getMessage()),
                             () -> Files.readString(file).strip())
               : Causes.cause(name + " is not set and " + file + " is absent").result();
    }

    private static Result<Target> target(Path file) {
        return Files.isRegularFile(file)
               ? properties(file).flatMap(GateConfig::named)
               : Result.success(Target.target(DEFAULT_REPO, DEFAULT_BASE));
    }

    private static Result<Map<String, String>> properties(Path file) {
        return fromFile("gate.properties", file).map(GateConfig::entries);
    }

    /// `key=value` lines; blank lines and `#` comments are skipped, a later duplicate wins.
    private static Map<String, String> entries(String text) {
        return text.lines()
                   .map(String::strip)
                   .filter(line -> !line.isEmpty()
                                   && !line.startsWith("#")
                                   && line.contains("="))
                   .collect(Collectors.toMap(line -> line.substring(0,
                                                                    line.indexOf('='))
                                                         .strip(),
                                             line -> line.substring(line.indexOf('=') + 1)
                                                         .strip(),
                                             (first, later) -> later));
    }

    private static Result<Target> named(Map<String, String> properties) {
        return Result.all(required(properties, "repo"), required(properties, "base")).map(Target::target);
    }

    private static Result<String> required(Map<String, String> properties, String name) {
        return Option.option(properties.get(name))
                     .filter(value -> !value.isBlank())
                     .fold(() -> Causes.cause("gate.properties names no " + name).<String> result(),
                           value -> Result.success(value.strip()));
    }

    record Target(String repo, String base) {
        static Target target(String repo, String base) {
            return new Target(repo, base);
        }
    }

    record unused() implements GateConfig {}
}
