package org.pragmatica.temper.v2.agent.adapter;

import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;
import org.pragmatica.temper.v2.agent.upload.UploadError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// RED STUB (ss4-red): the upload runs inline on the caller's thread, as before; no count of conflicts.
public final class UploadWorker {
    public static final int UNSTATED_EVERY = 10;

    private final RecordUploader uploader;
    private final Consumer<TicketAlarm> alarms;

    private UploadWorker(RecordUploader uploader, Consumer<TicketAlarm> alarms) {
        this.uploader = uploader;
        this.alarms = alarms;
    }

    public static UploadWorker uploadWorker(RecordUploader uploader,
                                            ExecutorService worker,
                                            Consumer<TicketAlarm> alarms) {
        return new UploadWorker(uploader, alarms);
    }

    public Unit hand(TicketId id) {
        uploader.upload(id).onFailure(cause -> alarm(id, cause));

        return unit();
    }

    private void alarm(TicketId id, org.pragmatica.lang.Cause cause) {
        if (! (cause instanceof UploadError.NotYetStated)) {
            alarms.accept(TicketAlarm.ofTicket("upload", id, cause));
        }
    }

    public Unit collect() {
        return unit();
    }
}
