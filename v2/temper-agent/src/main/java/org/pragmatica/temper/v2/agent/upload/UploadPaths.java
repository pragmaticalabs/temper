package org.pragmatica.temper.v2.agent.upload;

/// The names of the files a record upload and its acknowledgement touch, beside `BookPaths`' own. MARKED GUESS: the design names
/// no file for the archive or for "uploaded"; the archive's two source parts sit next to `record.json` under these names (S4's seal writes
/// them), and `uploaded` is an empty file the agent creates when the controller stored the record (`201` or `200`).
public sealed interface UploadPaths {
    /// The unit's log (S4's seal writes it); the archive keeps its last 2 MiB (design 1005, `ArchiveTars`).
    String LOG_TAIL = "log-tail.txt";
    /// The test-report XML.
    String REPORTS = "reports.xml";
    /// The archive: the uncompressed tar of the two parts above, kept by the seal before `record.json`; this file's bytes are what
    /// the upload sends and what `record.json`'s `archive.sha256` names.
    String ARCHIVE = "archive.tar";
    /// Present once the controller answered `201` or `200` for this ticket's record: only then may an ack delete the buffer.
    String UPLOADED = "uploaded";

    record unused() implements UploadPaths {}
}
