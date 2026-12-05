package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.upload.UploadBuffer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// STUB (red first).
public sealed interface DiskUploadBuffer {
    static UploadBuffer diskUploadBuffer(Path tickets) {
        return new UploadBuffer() {
            @Override
            public Result<Unit> markUploaded(TicketId id) {
                return success(unit());
            }

            @Override
            public Result<Boolean> uploaded(TicketId id) {
                return success(false);
            }

            @Override
            public Result<Unit> remove(TicketId id, String file) {
                return success(unit());
            }
        };
    }

    record unused() implements DiskUploadBuffer {}
}
