package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Cause;


/// Why the agent refuses to start: every refusal names the variable or the rule, never a value that could be the key. A refused controller
/// address is a `LinkError`.
public sealed interface ConfigError extends Cause {
    enum General implements ConfigError {
        MISSING_KEY("The agent key is missing: set TEMPER_AGENT_KEY"),
        MISSING_HOST("The host name is missing: set TEMPER_AGENT_HOST"),
        MISSING_STATE_DIR("No state directory: set TEMPER_AGENT_DIR or HOME"),
        MISSING_UID("The job uid is missing: set TEMPER_AGENT_UID to the numeric uid the agent and its jobs run as"),
        MISSING_JOB_SCRIPT("The job script is missing: set TEMPER_AGENT_JOB_SCRIPT to the absolute path of job.sh"),
        MISSING_GIT_MAX("The git limit is missing or no positive byte count: set TEMPER_AGENT_GIT_MAX to the figure agent-install writes into agent-limits.env");
        private final String message;
        General(String message) {
            this.message = message;
        }
        @Override
        public String message() {
            return message;
        }
    }
}
