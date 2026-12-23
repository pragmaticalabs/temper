package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why the agent refuses to start: every refusal names the variable or the rule, never a value that could be the key.
public sealed interface ConfigError extends Cause {
    enum General implements ConfigError {
        MISSING_KEY("The agent key is missing: set TEMPER_AGENT_KEY"),
        MISSING_HOST("The host name is missing: set TEMPER_AGENT_HOST"),
        MISSING_STATE_DIR("No state directory: set TEMPER_AGENT_DIR or HOME"),
        MISSING_UID("The job uid is missing: set TEMPER_AGENT_UID to the numeric uid the agent and its jobs run as"),
        MISSING_JOB_SCRIPT("The job script is missing: set TEMPER_AGENT_JOB_SCRIPT to the absolute path of job.sh"),
        MISSING_GIT_MAX("The git limit is missing or no positive byte count: set TEMPER_AGENT_GIT_MAX to the figure agent-install writes into agent-limits.env"),
        NOT_HTTP("The controller URL must be an absolute http or https URL with a host"),
        CREDENTIALS_IN_URL("The controller URL must not carry credentials: the key is TEMPER_AGENT_KEY");
        private final String message;
        General(String message) {
            this.message = message;
        }
        @Override
        public String message() {
            return message;
        }
    }

    record RemoteNotAllowed(String host, String message) implements ConfigError {
        public RemoteNotAllowed(String host, String message) {
            this.host = host;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<RemoteNotAllowed, String> FACTORY = Causes.forOneValue("The controller host %s is not on this host: set TEMPER_AGENT_ALLOW_REMOTE=1 to reach it",
                                                                                RemoteNotAllowed::new);

        public static RemoteNotAllowed remoteNotAllowed(String host) {
            return FACTORY.apply(host);
        }
    }

    record RemoteNeedsTls(String host, String message) implements ConfigError {
        public RemoteNeedsTls(String host, String message) {
            this.host = host;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<RemoteNeedsTls, String> FACTORY = Causes.forOneValue("The controller host %s is remote: the key may cross a network only over https",
                                                                              RemoteNeedsTls::new);

        public static RemoteNeedsTls remoteNeedsTls(String host) {
            return FACTORY.apply(host);
        }
    }
}
