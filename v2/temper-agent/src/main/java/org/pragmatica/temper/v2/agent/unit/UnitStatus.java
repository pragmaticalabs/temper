package org.pragmatica.temper.v2.agent.unit;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.UnitProperties;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Result.success;


/// What one `systemctl --user show` of one job unit says, all of it from ONE invocation (three properties read in three runs
/// are three instants, and no two of them agree with each other). A unit that is not loaded is its own value (`NotLoaded`:
/// the unit vanished); a unit that cannot be read is a failure, never `NotLoaded`.
///
/// `ExecMainCode` stays the tool's text and `ExitTable` reads it; `ExecMainStartTimestamp` and `ExecMainExitTimestamp` are typed
/// instants (none while the main process has not started or exited), the unit's own times for S4's `startedAt`/`endedAt`.
public sealed interface UnitStatus {
    /// The properties of one `show`, in the order the argument vector asks for them.
    List<String> PROPERTIES = List.of("LoadState",
                                      "ActiveState",
                                      "SubState",
                                      "Result",
                                      "ExecMainCode",
                                      "ExecMainStatus",
                                      "ExecMainStartTimestamp",
                                      "ExecMainExitTimestamp",
                                      "FragmentPath",
                                      "InvocationID",
                                      "ControlGroup");

    /// The unit is not in memory: it was collected or never started.
    record NotLoaded(String unit, String loadState) implements UnitStatus {
        public NotLoaded(String unit, String loadState) {
            this.unit = unit;
            this.loadState = loadState;
            Components.nonNull(this);
        }
    }

    /// The unit is in memory, running or ended (`RemainAfterExit=yes` keeps an ended one loaded).
    record Loaded(String unit,
                  String activeState,
                  String subState,
                  String result,
                  String execMainCode,
                  int execMainStatus,
                  Option<UtcInstant> execMainStart,
                  Option<UtcInstant> execMainExit,
                  String fragmentPath,
                  String invocationId,
                  String controlGroup) implements UnitStatus {
        public Loaded(String unit,
                      String activeState,
                      String subState,
                      String result,
                      String execMainCode,
                      int execMainStatus,
                      Option<UtcInstant> execMainStart,
                      Option<UtcInstant> execMainExit,
                      String fragmentPath,
                      String invocationId,
                      String controlGroup) {
            this.unit = unit;
            this.activeState = activeState;
            this.subState = subState;
            this.result = result;
            this.execMainCode = execMainCode;
            this.execMainStatus = execMainStatus;
            this.execMainStart = execMainStart;
            this.execMainExit = execMainExit;
            this.fragmentPath = fragmentPath;
            this.invocationId = invocationId;
            this.controlGroup = controlGroup;
            Components.nonNull(this);
        }
    }

    /// The unit name of a ticket, as the book and `systemctl` spell it.
    static String unitName(String ticket) {
        return "temper-job-" + ticket;
    }

    /// The argument vector of the one `show` of a unit: every property in one run, times in UTC.
    static List<String> show(String unit) {
        return List.of("systemctl",
                       "--user",
                       "show",
                       "--timestamp=utc",
                       "--property=" + String.join(",", PROPERTIES),
                       unit);
    }

    /// The argument vector of the one `show` of a unit under the given user manager.
    static List<String> show(UnitManager manager, String unit) {
        return manager.command("systemctl",
                               List.of("show", "--timestamp=utc", "--property=" + String.join(",", PROPERTIES), unit));
    }

    /// The status of the unit, from one run through the command seam, under the agent's own manager.
    static Result<UnitStatus> read(CommandRunner runner, String unit) {
        return read(runner, show(unit), unit);
    }

    /// The status of the unit under the given user manager, from one run through the command seam.
    static Result<UnitStatus> read(CommandRunner runner, UnitManager manager, String unit) {
        return read(runner, show(manager, unit), unit);
    }

    private static Result<UnitStatus> read(CommandRunner runner, List<String> command, String unit) {
        return runner.run(command)
                     .flatMap(output -> output.stdout(command))
                     .flatMap(UnitProperties::unitProperties)
                     .flatMap(properties -> unitStatus(unit, properties));
    }

    /// The status the properties of the unit describe: `not-found` is a unit that is gone, `loaded` one that is there, and any
    /// other load state (masked, an error) is a value the unit layer has no row for.
    static Result<UnitStatus> unitStatus(String unit, UnitProperties properties) {
        return properties.text("LoadState")
                         .flatMap(load -> switch (load) {
            case "not-found" -> success(new NotLoaded(unit, load));
            case "loaded" -> loaded(unit, properties);
            default -> UnitError.Unknown.unknown("LoadState " + load).result();
        });
    }

    private static Result<UnitStatus> loaded(String unit, UnitProperties properties) {
        return properties.texts(List.of("ActiveState",
                                        "SubState",
                                        "Result",
                                        "ExecMainCode",
                                        "FragmentPath",
                                        "InvocationID",
                                        "ControlGroup"))
                         .flatMap(texts -> numbered(unit, properties, texts));
    }

    private static Result<UnitStatus> numbered(String unit, UnitProperties properties, List<String> texts) {
        return properties.integer("ExecMainStatus")
                         .flatMap(status -> timed(unit, properties, texts, status));
    }

    private static Result<UnitStatus> timed(String unit, UnitProperties properties, List<String> texts, int status) {
        return properties.instant("ExecMainStartTimestamp")
                         .flatMap(start -> properties.instant("ExecMainExitTimestamp")
                                                     .map(exit -> loaded(unit, texts, status, start, exit)));
    }

    private static UnitStatus loaded(String unit,
                                     List<String> texts,
                                     int status,
                                     Option<UtcInstant> start,
                                     Option<UtcInstant> exit) {
        return new Loaded(unit,
                          texts.get(0),
                          texts.get(1),
                          texts.get(2),
                          texts.get(3),
                          status,
                          start,
                          exit,
                          texts.get(4),
                          texts.get(5),
                          texts.get(6));
    }
}
