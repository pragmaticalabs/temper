package org.pragmatica.temper.v2.agent.upload;


/// The names of the files a record upload and its acknowledgement touch, beside `BookPaths`' own. MARKED GUESS: the design names
/// no file for the archive or for "uploaded"; the archive's two parts sit next to `record.json` under these names (S4's seal writes
/// them), and `uploaded` is an empty file the agent creates when the controller stored the record (`201` or `200`).
public sealed interface UploadPaths {
    /// The tail of the unit's log, at most 2 MiB (design 1005).
    String LOG_TAIL = "log-tail.txt";
    /// The test-report XML.
    String REPORTS = "reports.xml";
    /// Present once the controller answered `201` or `200` for this ticket's record: only then may an ack delete the buffer.
    String UPLOADED = "uploaded";

    record unused() implements UploadPaths {}
}
