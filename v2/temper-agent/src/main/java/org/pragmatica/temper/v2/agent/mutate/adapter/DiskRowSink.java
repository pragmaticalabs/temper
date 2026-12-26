package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.mutate.OwnRun;
import org.pragmatica.temper.v2.agent.mutate.RowSink;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// MU1: a finished mutant's row is `rows/<mid>.json`, written to a temp file, fsynced, and renamed into place, so a reader sees a whole
/// row or none. Marked guess (G4): the row is `{id, outcome, killers}`, the outcome in its wire text; the directory is not fsynced.
public record DiskRowSink(Path rows) implements RowSink {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final String CONTROL_FILE = "control.json";

    private static final Fn1<Cause, String> NOT_PLAIN = Causes.forOneValue("A row's id must be a plain file name: %s");

    public DiskRowSink(Path rows) {
        this.rows = rows.normalize();
        Components.nonNull(this);
    }

    public static DiskRowSink diskRowSink(Path rows) {
        return new DiskRowSink(rows);
    }

    @Override
    public Result<Unit> seal(MutantRow row) {
        return Verify.ensure(rows.resolve(row.id() + ".json").normalize(),
                             target -> rows.equals(target.getParent()),
                             _ -> NOT_PLAIN.apply(row.id()))
                     .flatMap(target -> MAPPER.writeAsString(RowFile.rowFile(row.id(),
                                                                             row.outcome().text(),
                                                                             row.killers())).flatMap(text -> durable(target,
                                                                                                                     text)));
    }

    /// #497, #481: the control's evidence (red or green) is `control.json` beside the `rows` directory (`<out>/<id>/control.json`), written the way a row is (temp file, fsync, rename), before the first mutant is built or the driver ends with exit 16.
    @Override
    public Result<Unit> control(OwnRun control, List<String> unran) {
        var target = rows.resolveSibling(CONTROL_FILE);

        return MAPPER.writeAsString(ControlFile.controlFile(control, unran)).flatMap(text -> durable(target, text));
    }

    /// The control evidence sealed beside `rows`: none when the control file is not there (a record of an older agent, or a seal that failed), a failure when it is there and cannot be read. The three-way read of the one host-read seam (`HostAdapters.findIn`): only a missing file is `none`.
    public static Result<Option<ControlFile>> readControl(Path run) {
        return HostAdapters.findIn(run, "/" + CONTROL_FILE).flatMap(found -> found.map(text -> MAPPER.readString(text,
                                                                                                                 ControlFile.class).map(Option::some))
                                                                                  .or(Result.success(Option.<ControlFile> none())));
    }

    /// The block of the rows sealed in `rows` (C-MUTATE-WIRE-2): every whole `<mid>.json` (a `.tmp` of a sealing that did not finish is not a row), in file-name order. No directory is no row: an empty block (the control-red end seals none). A row that cannot be read, or one
    /// whose outcome is not a known text, fails the read: the seal records that as unreadable findings and never a block short of a mutant.
    public static Result<MutateBlock> read(Path rows) {
        return listed(rows).flatMap(files -> Result.allOf(files.stream().map(DiskRowSink::row).toList()))
                     .flatMap(MutateBlock::mutateBlock);
    }

    /// The three-way listing (C-S2-HOSTREAD M2), by listing and classifying how it ended, never by probing the directory first (a probe answers `false` for a directory it cannot see). Design-out: the one failure turned into a value is
    /// the JDK's `NoSuchFileException`, the host's own "no such file", which is no rows; every other failure (access denied, a file where the directory should be) stays a failure.
    private static Result<List<Path>> listed(Path rows) {
        return Result.lift(DiskRowSink::listFailure,
                           () -> drained(Files.list(rows)))
                     .fold(DiskRowSink::noRowsIsAnAnswer,
                           files -> Result.success(files));
    }

    private static Result<List<Path>> noRowsIsAnAnswer(Cause cause) {
        return cause == RowsCause.NO_ROWS
               ? Result.success(List.<Path> of())
               : cause.<List<Path>> result();
    }

    private static Cause listFailure(Throwable thrown) {
        return thrown instanceof NoSuchFileException
               ? RowsCause.NO_ROWS
               : Causes.fromThrowable(thrown);
    }

    private static List<Path> drained(Stream<Path> found) {
        try (found) {
            return found.filter(file -> file.getFileName()
                                            .toString()
                                            .endsWith(".json"))
                        .sorted()
                        .toList();
        }
    }

    /// The rows directory is not there: the control-red end seals no row.
    private enum RowsCause implements Cause {
        NO_ROWS("no rows directory");
        private final String message;
        RowsCause(String message) {
            this.message = message;
        }
        @Override
        public String message() {
            return message;
        }
    }

    private static Result<MutantRow> row(Path file) {
        return HostAdapters.bytes(file, Causes::fromThrowable)
                           .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                           .flatMap(text -> MAPPER.readString(text, RowFile.class))
                           .flatMap(parsed -> MutantOutcome.mutantOutcome(parsed.outcome()).map(outcome -> MutantRow.sealedRow(parsed.id(),
                                                                                                                               outcome,
                                                                                                                               parsed.killers())));
    }

    private static Result<Unit> durable(Path target, String text) {
        var temp = target.resolveSibling(target.getFileName() + ".tmp");

        return Result.lift(Causes::fromThrowable,
                           () -> Files.createDirectories(target.getParent()))
                     .flatMap(_ -> synced(temp, text))
                     .flatMap(_ -> Result.lift(Causes::fromThrowable,
                                               () -> Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE)))
                     .map(_ -> Unit.unit());
    }

    private static Result<Unit> synced(Path temp, String text) {
        return Result.lift(Causes::fromThrowable,
                           () -> FileChannel.open(temp,
                                                  StandardOpenOption.CREATE,
                                                  StandardOpenOption.TRUNCATE_EXISTING,
                                                  StandardOpenOption.WRITE))
                     .flatMap(channel -> closed(channel,
                                                written(channel,
                                                        ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8))).flatMap(_ -> Result.lift(Causes::fromThrowable,
                                                                                                                                         () -> channel.force(true)))));
    }

    /// Every byte is written: a channel write may take fewer than it was given, so the write repeats until the buffer is empty.
    private static Result<Unit> written(FileChannel channel, ByteBuffer buffer) {
        var done = Result.unitResult();

        while (done.isSuccess() && buffer.hasRemaining()) {
            done = Result.lift(Causes::fromThrowable, () -> channel.write(buffer)).map(_ -> Unit.unit());
        }

        return done;
    }

    /// The channel is closed on every way out of the write: the failure of the write is the one returned, a close that fails after
    /// a good write is the failure.
    private static Result<Unit> closed(FileChannel channel, Result<Unit> outcome) {
        return Result.lift(Causes::fromThrowable, channel::close).fold(closeFailure -> outcome.flatMap(_ -> closeFailure.<Unit> result()),
                                                                       _ -> outcome);
    }

    /// The control's file shape (#497, #481): the testcases its build ran, over every class, and its failing `<classname>#<name>`. Marked guess: no per-plugin split, `OwnRun` has none.
    /// #457: `unbuilt` says the build itself failed or did not compile; `unran` names the expected classes that ran no testcase. A file of an older agent has neither: `unbuilt` then reads as none, which is no statement about the build, and `unran` as empty.
    public record ControlFile(int testcases, List<String> failures, Option<Boolean> unbuilt, List<String> unran) {
        public ControlFile(int testcases, List<String> failures, Option<Boolean> unbuilt, List<String> unran) {
            this.testcases = testcases;
            this.failures = List.copyOf(failures);
            this.unbuilt = unbuilt;
            this.unran = unran == null
                         ? List.of()
                         : List.copyOf(unran);
            Components.nonNull(this);
        }

        public static ControlFile controlFile(OwnRun control, List<String> unran) {
            return new ControlFile(control.testcasesByClass().values().stream().mapToInt(Integer::intValue).sum(),
                                   control.failures(),
                                   Option.some(control.exitCode() != 0 || control.compileError()),
                                   unran);
        }
    }

    /// The row's file shape.
    /// `killers` (#539) is absent in a row an older agent sealed: it reads as empty.
    record RowFile(String id, String outcome, List<String> killers) {
        public RowFile(String id, String outcome, List<String> killers) {
            this.id = id;
            this.outcome = outcome;
            this.killers = killers == null
                           ? List.of()
                           : List.copyOf(killers);
            Components.nonNull(this);
        }

        public static RowFile rowFile(String id, String outcome, List<String> killers) {
            return new RowFile(id, outcome, killers);
        }
    }
}
