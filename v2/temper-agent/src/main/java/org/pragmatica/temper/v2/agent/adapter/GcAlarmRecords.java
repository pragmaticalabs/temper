package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.gc.GcAlarm;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.pragmatica.lang.Unit.unit;


/// The durable record of an alarm the collection owes (C-V2-GC-LIMITS (b)): `<root>/gc-alarms/<step>.<ticket>`, written (staged, then moved into place) BEFORE the collection deletes the ticket it is about, and removed once the alarm
/// was handed to the alarm sink. The file name is the dedup key: one record per step and ticket, so a collection that runs again after a restart overwrites the same record and the alarm is delivered once per record.
/// Guarantee: a process crash between the delete and the delivery loses no alarm (the next collection reads the record and delivers it); a crash between the delivery and the removal delivers it once more. A power loss is not
/// covered: the record is not forced to the disk.
final class GcAlarmRecords {
    private static final String DIRECTORY = "gc-alarms";

    private GcAlarmRecords() {}

    static Result<Unit> persisted(Path root, List<GcAlarm> alarms) {
        return alarms.isEmpty()
               ? Result.success(unit())
               : Result.allOf(alarms.stream().map(alarm -> written(root, alarm)).toList()).map(_ -> unit());
    }

    /// The records on the disk, in their step order, whatever process wrote them. The directory is read, never probed: a directory
    /// that is not there is the read's own `Absent` outcome, and it holds no records (nothing is owed).
    static Result<List<GcAlarm>> pending(Path root) {
        var directory = root.resolve(DIRECTORY);

        return Result.lift(thrown -> HostAdapters.failure(thrown,
                                                          directory.toString()),
                           () -> drained(Files.list(directory)))
                     .fold(GcAlarmRecords::absentOwesNothing,
                           names -> Result.success(alarmsOf(names)));
    }

    /// A record whose removal fails stays and is delivered once more by the next collection after a restart; the failure is not worth an alarm of its own.
    static Unit removed(Path root, String step, String ticket) {
        try {
            Files.deleteIfExists(root.resolve(DIRECTORY).resolve(step + "." + ticket));
        } catch (IOException ignored) {
            return unit();
        }

        return unit();
    }

    static String key(GcAlarm alarm) {
        return alarm.kind()
                    .step() + "." + alarm.ticket();
    }

    private static Result<Unit> written(Path root, GcAlarm alarm) {
        var directory = root.resolve(DIRECTORY);
        var target = directory.resolve(key(alarm));

        return Result.lift(thrown -> HostAdapters.failure(thrown,
                                                          directory.toString()),
                           () -> Files.createDirectories(directory))
                     .flatMap(made -> Result.lift(thrown -> HostAdapters.failure(thrown,
                                                                                 target.toString()),
                                                  () -> Files.write(directory.resolve(key(alarm)
                                                                                     + "." + UUID.randomUUID()
                                                                                     + ".tmp"),
                                                                    new byte[0])))
                     .flatMap(staged -> Result.lift(thrown -> HostAdapters.failure(thrown,
                                                                                   target.toString()),
                                                    () -> Files.move(staged,
                                                                     target,
                                                                     StandardCopyOption.ATOMIC_MOVE,
                                                                     StandardCopyOption.REPLACE_EXISTING)))
                     .map(_ -> unit());
    }

    private static Result<List<GcAlarm>> absentOwesNothing(Cause cause) {
        return cause instanceof Absent
               ? Result.success(List.of())
               : cause.result();
    }

    /// The names of the listing, read to the end and the stream closed.
    private static List<String> drained(Stream<Path> entries) {
        try (entries) {
            return entries.map(entry -> entry.getFileName()
                                             .toString())
                          .toList();
        }
    }

    /// The record's ticket is what follows the step's lead in its name; `HostText.after` takes the name apart (C-S2-PARSE), a staged `.tmp` is no record.
    private static List<GcAlarm> alarmsOf(List<String> names) {
        return names.stream()
                    .flatMap(name -> Arrays.stream(GcAlarm.Kind.values())
                                           .flatMap(kind -> recordOf(kind, name)))
                    .filter(alarm -> !alarm.ticket()
                                           .endsWith(".tmp"))
                    .sorted(Comparator.comparing(GcAlarm::kind).thenComparing(GcAlarm::ticket))
                    .toList();
    }

    private static Stream<GcAlarm> recordOf(GcAlarm.Kind kind, String name) {
        return HostText.after(kind.step() + ".", name)
                       .map(ticket -> GcAlarm.gcAlarm(kind, ticket))
                       .stream();
    }
}
