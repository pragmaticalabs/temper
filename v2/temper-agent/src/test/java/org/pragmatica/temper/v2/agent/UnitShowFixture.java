package org.pragmatica.temper.v2.agent;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.UnitManager;
import org.pragmatica.temper.v2.agent.unit.UnitStatus;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

/// `systemctl show` texts and a runner that answers one: the unit layer's only view of a unit.
final class UnitShowFixture {
    static final String UNIT = "temper-job-t00000000001";
    static final String STARTED = "Fri 2026-12-04 20:44:59 UTC";
    static final String EXITED = "Fri 2026-12-04 20:49:30 UTC";

    static final String STARTED_LATER = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
                                                         .withZone(ZoneOffset.UTC)
                                                         .format(Instant.now().plus(Duration.ofHours(1)));

    private UnitShowFixture() {}

    /// A loaded unit that has ended, in the order `systemctl` prints (not the order the argument vector asks).
    /// The user manager of the job uid the unit reads are addressed to.
    static final UnitManager MANAGER = new UnitManager("1001");

    static String ended(String result, String code, int status) {
        return text("ActiveState=active", "SubState=exited", "Result=" + result, "ExecMainCode=" + code, "ExecMainStatus=" + status,
                    "ExecMainStartTimestamp=" + STARTED, "ExecMainExitTimestamp=" + EXITED);
    }

    /// A loaded unit whose main process exited, in the given manager state (a stop job leaves it `inactive` or `deactivating`, never `active/exited`).
    static String shown(String activeState, String subState, String result, String code, int status) {
        return text("ActiveState=" + activeState, "SubState=" + subState, "Result=" + result, "ExecMainCode=" + code, "ExecMainStatus=" + status,
                    "ExecMainStartTimestamp=" + STARTED, "ExecMainExitTimestamp=" + EXITED);
    }

    /// A loaded unit whose main process has not exited.
    static String running() {
        return text("ActiveState=active", "SubState=running", "Result=success", "ExecMainCode=0", "ExecMainStatus=0",
                    "ExecMainStartTimestamp=" + STARTED, "ExecMainExitTimestamp=");
    }

    /// A loaded, running unit with the given identity and placement, for the stop and the start.
    static String identified(String fragmentPath, String invocationId, String controlGroup) {
        return String.join("\n",
                           "LoadState=loaded", "ActiveState=active", "SubState=running", "Result=success", "ExecMainCode=0", "ExecMainStatus=0",
                           "ExecMainStartTimestamp=" + STARTED, "ExecMainExitTimestamp=", "FragmentPath=" + fragmentPath,
                           "InvocationID=" + invocationId, "ControlGroup=" + controlGroup, "TimeoutStopUSec=30s") + "\n";
    }

    /// A running unit as the agent's own start leaves it for `TICKET`: its main process started an hour from now (after any grant of the test).
    static String adoptable(String invocationId, String controlGroup) {
        return adoptable(invocationId, controlGroup, StopFixture.TICKET.value(), STARTED_LATER);
    }

    static String adoptable(String invocationId, String controlGroup, String ticket, String startedAt) {
        return identified(StopFixture.FRAGMENT, invocationId, controlGroup).replace("ExecMainStartTimestamp=" + STARTED, "ExecMainStartTimestamp=" + startedAt)
               + "Environment=\"MAVEN_ARGS=-B verify\" TEMPER_TICKET=" + ticket + " DOCKER_HOST=unix:///run/user/1001/docker.sock\n";
    }

    /// The same unit after its main process exited with `status`: it stays loaded and reports no control group.
    static String endedAdoptable(int status) {
        return adoptable(StopFixture.INVOCATION, "").replace("ActiveState=active\nSubState=running\nResult=success", status == 0
                                                             ? "ActiveState=active\nSubState=exited\nResult=success"
                                                             : "ActiveState=failed\nSubState=failed\nResult=exit-code")
                                                    .replace("ExecMainCode=0\nExecMainStatus=0", "ExecMainCode=1\nExecMainStatus=" + status)
                                                    .replace("ExecMainExitTimestamp=", "ExecMainExitTimestamp=" + STARTED_LATER);
    }

    /// A loaded unit that failed before its main process ran: no start, no exit.
    static String failedToStart() {
        return String.join("\n",
                           "LoadState=loaded", "ActiveState=failed", "SubState=failed", "Result=resources", "ExecMainCode=0", "ExecMainStatus=0",
                           "ExecMainStartTimestamp=", "ExecMainExitTimestamp=", "FragmentPath=/run/user/1001/systemd/transient/temper-job-t00000000001.service",
                           "InvocationID=0f1e2d3c4b5a69788796a5b4c3d2e1f0", "ControlGroup=", "TimeoutStopUSec=30s") + "\n";
    }

    /// A loaded unit whose `Result` is `timeout` and whose main process never ran (a start-phase timeout): no start, no exit.
    static String timedOutBeforeMain(String activeState) {
        return String.join("\n",
                           "LoadState=loaded", "ActiveState=" + activeState, "SubState=" + activeState, "Result=timeout", "ExecMainCode=0", "ExecMainStatus=0",
                           "ExecMainStartTimestamp=", "ExecMainExitTimestamp=", "FragmentPath=/run/user/1001/systemd/transient/temper-job-t00000000001.service",
                           "InvocationID=0f1e2d3c4b5a69788796a5b4c3d2e1f0", "ControlGroup=", "TimeoutStopUSec=30s") + "\n";
    }

    private static String text(String... lines) {
        var all = new ArrayList<String>();

        all.add("LoadState=loaded");
        all.addAll(List.of(lines));
        all.addAll(List.of("FragmentPath=/run/user/1001/systemd/transient/temper-job-t00000000001.service",
                           "InvocationID=0f1e2d3c4b5a69788796a5b4c3d2e1f0",
                           "ControlGroup=/user.slice/user-1001.slice/user@1001.service/temper.slice/temper-job-t00000000001.service",
                           "TimeoutStopUSec=30s"));
        return String.join("\n", all) + "\n";
    }

    /// The text of a unit that is not in memory: `systemctl show` still prints its defaults.
    static String notFound() {
        return "LoadState=not-found\nActiveState=inactive\nSubState=dead\nResult=success\nExecMainCode=0\nExecMainStatus=0\n"
               + "ExecMainStartTimestamp=\nExecMainExitTimestamp=\nFragmentPath=\nInvocationID=\nControlGroup=\n";
    }

    /// A loaded status, built directly, for the exit table's rows.
    static UnitStatus.Loaded loaded(String result, String code, int status, boolean exited) {
        return new UnitStatus.Loaded(UNIT,
                                     "active",
                                     "exited",
                                     result,
                                     code,
                                     status,
                                     Option.some(UtcInstant.fromWire("2026-12-04T20:44:59Z")),
                                     exited
                                     ? Option.some(UtcInstant.fromWire("2026-12-04T20:49:30Z"))
                                     : Option.none(),
                                     "/run/user/1001/systemd/transient/temper-job-t00000000001.service",
                                     "0f1e2d3c4b5a69788796a5b4c3d2e1f0",
                                     "/user.slice/x.service",
                                     Option.some(Duration.ofSeconds(30)));
    }

    /// A runner that answers every command with the text and exit, and keeps the commands it was asked.
    static final class Showing implements RendersEnvironment {
        final List<List<String>> commands = new ArrayList<>();
        private final int exit;
        private final String text;

        Showing(int exit, String text) {
            this.exit = exit;
            this.text = text;
        }

        static Showing showing(String text) {
            return new Showing(0, text);
        }

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            commands.add(argv);
            return Result.success(CommandOutput.commandOutput(exit, text));
        }
    }
}
