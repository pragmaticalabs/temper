package org.pragmatica.temper.v2.agent.upload;

import java.time.Duration;
import java.util.function.Consumer;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// STUB (red first).
public record RecordUploader(TicketBytes files,
                             UploadBuffer buffer,
                             RecordTransport transport,
                             Consumer<Alarm> alarms,
                             Fn1<Result<Unit>, Duration> sleeper) {
    public static final int ATTEMPTS = 3;

    public RecordUploader(TicketBytes files,
                          UploadBuffer buffer,
                          RecordTransport transport,
                          Consumer<Alarm> alarms,
                          Fn1<Result<Unit>, Duration> sleeper) {
        this.files = files;
        this.buffer = buffer;
        this.transport = transport;
        this.alarms = alarms;
        this.sleeper = sleeper;
        Components.nonNull(this);
    }

    public static RecordUploader recordUploader(TicketBytes files,
                                                UploadBuffer buffer,
                                                RecordTransport transport,
                                                Consumer<Alarm> alarms,
                                                Fn1<Result<Unit>, Duration> sleeper) {
        return new RecordUploader(files, buffer, transport, alarms, sleeper);
    }

    public Result<Unit> upload(TicketId id) {
        return UploadError.NoRecord.noRecord(id.value()).result();
    }
}
