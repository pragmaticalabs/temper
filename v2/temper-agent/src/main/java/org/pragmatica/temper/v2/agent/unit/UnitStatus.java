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

    /// The argument vector of the one `show` of a unit: every property in one run, times in UTC.
    static List<String> show(String unit) {
        return List.of("systemctl",
                       "--user",
                       "show",
                       "--timestamp=utc",
                       "--property=" + String.join(",", PROPERTIES),
                       unit);
    }

    /// The status of the unit, from one run through the command seam.
    static Result<UnitStatus> read(CommandRunner runner, String unit) {
        return runner.run(show(unit))
                     .flatMap(output -> output.stdout(show(unit)))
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
        return Result.all(properties.text("ActiveState"),
                          properties.text("SubState"),
                          properties.text("Result"),
                          properties.text("ExecMainCode"),
                          properties.integer("ExecMainStatus"),
                          properties.instant("ExecMainStartTimestamp"),
                          properties.instant("ExecMainExitTimestamp"),
                          properties.text("FragmentPath"),
                          properties.text("InvocationID"))
                     .flatMap((active, sub, result, code, status, start, exit, fragment, invocation) -> properties.text("ControlGroup")
                                                                                                                  .map(group -> new Loaded(unit,
                                                                                                                                           active,
                                                                                                                                           sub,
                                                                                                                                           result,
                                                                                                                                           code,
                                                                                                                                           status,
                                                                                                                                           start,
                                                                                                                                           exit,
                                                                                                                                           fragment,
                                                                                                                                           invocation,
                                                                                                                                           group)));
    }
}
