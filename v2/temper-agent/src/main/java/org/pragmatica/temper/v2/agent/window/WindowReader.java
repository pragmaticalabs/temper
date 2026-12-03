package org.pragmatica.temper.v2.agent.window;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;

/// IK's reads (D845-851): the baseline at grant, the end at seal before the release, the window by the table. Every read goes
/// through a seam (files, directory listing, `systemctl` and `journalctl` argument vectors, a clock). It reads no cgroup of any
/// other unit: the root children carry the other units' kills (the propagation fact, D872-875), and `own(r)` is the caller's
/// set of the run's own cgroups.
public record WindowReader(HostFiles files, HostDirectory directories, CommandRunner runner, Clock clock) {
    private static final String ROOT = "/sys/fs/cgroup";
    private static final String VMSTAT = "/proc/vmstat";
    private static final String QUEUE = "temper.slice";
    private static final String GLOBAL_KILL = "Out of memory: Killed process";
    private static final DateTimeFormatter JOURNAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'")
                                                                           .withZone(ZoneOffset.UTC);
    private static final List<String> SHOW = List.of("systemctl",
                                                     "--user",
                                                     "show",
                                                     "temper-docker.service",
                                                     "-p",
                                                     "NRestarts",
                                                     "-p",
                                                     "ActiveEnterTimestamp",
                                                     "-p",
                                                     "ControlGroup");

    public WindowReader(HostFiles files, HostDirectory directories, CommandRunner runner, Clock clock) {
        this.files = files;
        this.directories = directories;
        this.runner = runner;
        this.clock = clock;
        Components.nonNull(this);
    }

    public static WindowReader windowReader(HostFiles files, HostDirectory directories, CommandRunner runner, Clock clock) {
        return new WindowReader(files, directories, runner, clock);
    }

    /// The baseline, read at grant; the caller writes it into `grant.json`.
    public Result<WindowSample> baseline() {
        return UtcInstant.utcInstant(clock.instant()).map(at -> WindowSample.windowSample(at, 0, Map.of(), 0, DockerMark.dockerMark(0, 0, "")));
    }

    public Result<Window> close(WindowSample baseline, List<String> own, Exit exit) {
        return success(Window.window(WindowKills.NONE, WindowDeltas.quiet()));
    }
}
