package org.pragmatica.temper.v2.agent.upload;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// `PUT /agent/v1/records/<id>` (design 1005), as the uploader sees it: the record's exact bytes and the archive's (the tar the record's `archive.sha256` names) go out, the
/// controller's status comes back, with the reason a `409` names (`RecordAnswer`). Every answer the controller gives is a status (`201`, `200`, `409`, any other), a success of this
/// call; only a failure to talk (or a body that cannot be sent) is a failure, `Unreachable` when another attempt may mend it.
public interface RecordTransport {
    Result<RecordAnswer> put(TicketId id, byte[] record, byte[] archive);
}
