package org.pragmatica.temper.v2.agent;

import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.adapter.AgentEnvironment;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.KEY_VALUE;

/// `main`'s refusals (brief item 1): no key, a controller on another machine without https and the pin of its certificate (the key
/// crosses a network), no host name, a URL that carries credentials. The key's value is read from the environment map
/// and appears nowhere a person could read: not in the config's text, not in any refusal.
class AgentRefusalsTest {
    private static final String PIN = "a".repeat(64);

    private static Map<String, String> env(String... overrides) {
        var env = new HashMap<String, String>();
        env.put("TEMPER_AGENT_KEY", KEY_VALUE);
        env.put("TEMPER_AGENT_HOST", "cloudbb-10");
        env.put("HOME", "/home/temper");
        env.put("TEMPER_AGENT_UID", "1001");
        env.put("TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh");
        env.put("TEMPER_AGENT_GIT_MAX", "536870912");
        for (int i = 0; i < overrides.length; i += 2) {
            if (overrides[i + 1] == null) {
                env.remove(overrides[i]);
            } else {
                env.put(overrides[i], overrides[i + 1]);
            }
        }
        return env;
    }

    private static String refusal(Map<String, String> env) {
        return AgentEnvironment.read(env).fold(cause -> cause.message(), config -> "ACCEPTED");
    }

    private static String unitRefusal(Map<String, String> env) {
        return AgentEnvironment.unitArgv(env).fold(cause -> cause.message(), argv -> "ACCEPTED");
    }

    @Test
    void defaults_areTheLoopbackController() {
        var config = AgentEnvironment.read(env()).unwrap();

        assertThat(config.controller()).isEqualTo(URI.create("http://127.0.0.1:8443"));
        assertThat(config.host()).isEqualTo("cloudbb-10");
        assertThat(config.fault().isEmpty()).isTrue();
    }

    @Test
    void noKey_refusesToStart_naming_theVariable() {
        assertThat(refusal(env("TEMPER_AGENT_KEY", null))).contains("TEMPER_AGENT_KEY");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankKey_refusesToStart(String blank) {
        assertThat(refusal(env("TEMPER_AGENT_KEY", blank))).contains("TEMPER_AGENT_KEY");
    }

    @Test
    void noHostName_refusesToStart() {
        assertThat(refusal(env("TEMPER_AGENT_HOST", null))).contains("TEMPER_AGENT_HOST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:8443", "http://localhost:9000", "http://[::1]:8443"})
    void loopbackControllers_areAccepted(String url) {
        assertThat(refusal(env("TEMPER_AGENT_CONTROLLER_URL", url))).isEqualTo("ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://10.0.0.5:8443", "http://controller.example:8443", "http://127.evil.example:8443"})
    void remoteController_overPlainHttp_isRefused_withAndWithoutAPin(String url) {
        assertThat(refusal(env("TEMPER_AGENT_CONTROLLER_URL", url))).contains("https");
        assertThat(refusal(env("TEMPER_AGENT_CONTROLLER_URL", url, "TEMPER_AGENT_CONTROLLER_PIN", PIN))).contains("https");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://10.0.0.5:8443", "https://controller.example:8443", "https://127.0.0.1:8443"})
    void anHttpsController_isAccepted_onlyWithAPin(String url) {
        assertThat(refusal(env("TEMPER_AGENT_CONTROLLER_URL", url))).contains("pin");
        assertThat(refusal(env("TEMPER_AGENT_CONTROLLER_URL", url, "TEMPER_AGENT_CONTROLLER_PIN", "not-a-pin"))).contains("64 lowercase hex");
        assertThat(refusal(env("TEMPER_AGENT_CONTROLLER_URL", url, "TEMPER_AGENT_CONTROLLER_PIN", PIN))).isEqualTo("ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///etc/passwd", "ftp://127.0.0.1", "not a url", "127.0.0.1:8443", "http://user:pw@127.0.0.1:8443"})
    void malformedOrCredentialedUrl_isRefused(String url) {
        assertThat(refusal(env("TEMPER_AGENT_CONTROLLER_URL", url))).isNotEqualTo("ACCEPTED");
    }

    @Test
    void faultPoint_isSelectedByName_andAnUnknownNameIsRefused() {
        var selected = AgentEnvironment.read(env("TEMPER_AGENT_FAULT", "ib1-step3-answer-read")).unwrap();

        assertThat(selected.fault().or(FaultPoint.ACCEPT_WRITTEN)).isEqualTo(FaultPoint.ANSWER_READ);
        assertThat(refusal(env("TEMPER_AGENT_FAULT", "ib1-step9"))).contains("ib1-step9");
    }

    @Test
    void theKeyValue_appearsInNoRefusalAndNoText() {
        var refusals = new String[] {
            refusal(env("TEMPER_AGENT_CONTROLLER_URL", "http://10.0.0.5:8443")),
            refusal(env("TEMPER_AGENT_CONTROLLER_URL", "not a url")),
            refusal(env("TEMPER_AGENT_HOST", null)),
            refusal(env("TEMPER_AGENT_FAULT", "nope")),
            AgentEnvironment.read(env()).unwrap().toString()
        };

        assertThat(refusals).noneMatch(text -> text.contains(KEY_VALUE));
    }

    @Test
    void config_cannotBeBuiltWithoutAKey_throughTheFactory() {
        assertThat(AgentKey.agentKey(null).isFailure()).isTrue();
    }

    @Test
    void assemble_refusesWithoutAKey_andBuildsWithOne(@TempDir Path home) {
        var good = env("HOME", home.toString());

        assertThat(AgentMain.assemble(env("TEMPER_AGENT_KEY", null, "HOME", home.toString()), MountFixture.clean(home), AgentSeams.production()).isFailure()).isTrue();
        assertThat(AgentMain.assemble(good, MountFixture.clean(home), AgentSeams.production()).isSuccess()).isTrue();
    }

    @Test
    void assemble_refusesWithoutAHomeToKeepTheEpochIn(@TempDir Path home) {
        assertThat(AgentMain.assemble(env("HOME", null), MountFixture.clean(home), AgentSeams.production()).isFailure()).isTrue();
    }

    @Test
    void assemble_refusesWithoutTheJobUidOrTheJobScript_namingTheVariable(@TempDir Path home) {
        assertThat(unitRefusal(env("HOME", home.toString(), "TEMPER_AGENT_UID", null))).contains("TEMPER_AGENT_UID");
        assertThat(unitRefusal(env("HOME", home.toString(), "TEMPER_AGENT_JOB_SCRIPT", null))).contains("TEMPER_AGENT_JOB_SCRIPT");
        assertThat(AgentMain.assemble(env("HOME", home.toString(), "TEMPER_AGENT_UID", null), MountFixture.clean(home), AgentSeams.production()).isFailure()).isTrue();
    }

    /// temper#567: the limit of git's scope is agent-install's figure, never one of the agent's own.
    @Test
    void assemble_refusesWithoutTheGitFigure_namingTheVariable(@TempDir Path home) {
        for (var figure : new String[] {null, "0", "-1", "512M"}) {
            var assembled = AgentMain.assemble(env("HOME", home.toString(), "TEMPER_AGENT_GIT_MAX", figure), MountFixture.clean(home), AgentSeams.production());

            assertThat(assembled.isFailure()).as("figure " + figure).isTrue();
            assertThat(assembled.toString()).contains("TEMPER_AGENT_GIT_MAX");
        }
    }

    @Test
    void assemble_refusesAUidThatIsNotDigitsAndAScriptThatIsNotAbsolute(@TempDir Path home) {
        assertThat(AgentMain.assemble(env("HOME", home.toString(), "TEMPER_AGENT_UID", "temper"), MountFixture.clean(home), AgentSeams.production()).isFailure()).isTrue();
        assertThat(AgentMain.assemble(env("HOME", home.toString(), "TEMPER_AGENT_JOB_SCRIPT", "job.sh"), MountFixture.clean(home), AgentSeams.production()).isFailure()).isTrue();
    }
}
