package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// SEAM (record assembly, delta-log-laneclose §1.1): where the seal gets the run's archive and where it keeps it. `assemble` reads
/// the run's log tail and reports and builds the archive from them (the log cut to its 2 MiB bound, never refused); `keep` puts
/// the archive's bytes beside the record, so the upload sends exactly the bytes whose sha256 the record names. The seal keeps the
/// archive BEFORE it writes the record: a sealed record never exists without its archive. An `assemble` that fails with `ArchiveAbandoned`
/// (the archive failed twice, C-378) is not retried: the seal is `LOST(archive-failed)` and carries `abandoned`, the archive of no parts.
public interface ArchiveStore {
    Result<Archive> assemble(TicketId id);
    Result<Archive> abandoned(TicketId id);
    Result<Unit> keep(TicketId id, Archive archive);
}
