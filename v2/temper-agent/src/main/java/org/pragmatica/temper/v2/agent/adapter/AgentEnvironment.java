package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.nio.file.Path;
import java.util.Map;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.adapter.AgentConfig.Remote;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.entry.ConfigError;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;

import static org.pragmatica.lang.Result.success;


/// The agent's settings, read from its environment (MARKED GUESS: the names; the design names none). The key's value is read
/// into an `AgentKey` and is never printed, joined into a message or kept as text; a refusal names the variable, not what was in
/// it.
///
/// | Variable | Meaning |
/// |---|---|
/// | `TEMPER_AGENT_KEY` | the agent's Terra API key (required) |
/// | `TEMPER_AGENT_HOST` | the host's name (required; the unit sets it from `%H`) |
/// | `TEMPER_AGENT_CONTROLLER_URL` | the controller, default `http://127.0.0.1:8443` |
/// | `TEMPER_AGENT_ALLOW_REMOTE` | `1` lets a non-loopback controller be named, over https only |
/// | `TEMPER_AGENT_FAULT` | a fault point's name, for the S3A kill matrix |
/// | `TEMPER_AGENT_DIR` | the state directory, default `$HOME/.temper` |
/// | `TEMPER_AGENT_UID` | the numeric uid the agent and its job units run as, whose user manager starts them (required; S-START) |
/// | `TEMPER_AGENT_JOB_SCRIPT` | the absolute, normalised path of `job.sh`, the unit's command (required; S-START) |
/// | `TEMPER_AGENT_GIT_MAX` | the memory limit of the workspace maker's `git`, in bytes, from `agent-limits.env` (required; temper#567) |
public sealed interface AgentEnvironment {
    String KEY = "TEMPER_AGENT_KEY";
    String HOST = "TEMPER_AGENT_HOST";
    String CONTROLLER_URL = "TEMPER_AGENT_CONTROLLER_URL";
    String ALLOW_REMOTE = "TEMPER_AGENT_ALLOW_REMOTE";
    String FAULT = "TEMPER_AGENT_FAULT";
    String DIR = "TEMPER_AGENT_DIR";
    String UID = "TEMPER_AGENT_UID";
    String JOB_SCRIPT = "TEMPER_AGENT_JOB_SCRIPT";
    String GIT_MAX = "TEMPER_AGENT_GIT_MAX";

    static Result<AgentConfig> read(Map<String, String> env) {
        return Result.all(AgentKey.agentKey(env.get(KEY)),
                          controller(env),
                          fault(env))
                     .flatMap((key, url, point) -> AgentConfig.agentConfig(url,
                                                                           remote(env),
                                                                           key,
                                                                           env.get(HOST),
                                                                           point));
    }

    /// The argument vector builder of the job units: the uid and the job script the environment names, each checked by `UnitArgv`.
    static Result<UnitArgv> unitArgv(Map<String, String> env) {
        return Result.all(present(env, UID).toResult(ConfigError.General.MISSING_UID),
                          present(env, JOB_SCRIPT).toResult(ConfigError.General.MISSING_JOB_SCRIPT))
                     .flatMap(UnitArgv::unitArgv)
                     .map(plain -> plain.withToolchain(ToolchainFile.ENVIRONMENT));
    }

    /// The memory limit of `git` in bytes: agent-install's figure (temper-terms `derive agent git_max`), with no default, so an agent without it does not start.
    static Result<Long> gitMax(Map<String, String> env) {
        return present(env, GIT_MAX).toResult(ConfigError.General.MISSING_GIT_MAX)
                      .flatMap(text -> HostText.count(GIT_MAX, text).mapError(_ -> ConfigError.General.MISSING_GIT_MAX))
                      .flatMap(bytes -> Verify.ensure(bytes, Verify.Is::positive, ConfigError.General.MISSING_GIT_MAX));
    }

    /// The state directory: `TEMPER_AGENT_DIR`, or `.temper` under `HOME` (design 5.1: `~/.temper`).
    static Result<Path> stateDir(Map<String, String> env) {
        return present(env, DIR).map(Path::of)
                      .orElse(() -> present(env, "HOME").map(home -> Path.of(home, ".temper")))
                      .toResult(ConfigError.General.MISSING_STATE_DIR);
    }

    private static Result<URI> controller(Map<String, String> env) {
        return Result.lift(thrown -> ConfigError.General.NOT_HTTP,
                           () -> URI.create(present(env, CONTROLLER_URL).or(AgentConfig.DEFAULT_CONTROLLER)));
    }

    private static Result<Option<FaultPoint>> fault(Map<String, String> env) {
        return present(env, FAULT).map(AgentEnvironment::selected)
                      .or(noFault());
    }

    private static Result<Option<FaultPoint>> selected(String name) {
        return FaultPoint.faultPoint(name).map(Option::some);
    }

    private static Result<Option<FaultPoint>> noFault() {
        return success(Option.none());
    }

    private static Remote remote(Map<String, String> env) {
        return present(env, ALLOW_REMOTE).filter("1"::equals)
                      .map(on -> Remote.ALLOWED)
                      .or(Remote.LOOPBACK_ONLY);
    }

    private static Option<String> present(Map<String, String> env, String name) {
        return Option.option(env.get(name))
                     .map(String::trim)
                     .filter(text -> !text.isEmpty());
    }

    record unused() implements AgentEnvironment {}
}
