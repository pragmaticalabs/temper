package org.pragmatica.temper.v2.protocol.record;

/// The one size bound of a record upload (design 1005, C-RPAB-BOUND): the record's bytes and the archive's bytes together, as they are
/// stored, are at most `STORED_LIMIT`. The agent refuses a larger pair before it sends anything; the controller counts the same
/// quantity on the bytes it decodes. The upload travels as `{"record_b64":"..","archive_b64":".."}`, so the controller must read a body
/// larger than the bytes it stores before it can count them: `encodedLimit` is the cap of that read, computed from `STORED_LIMIT` (base64
/// writes four characters for three bytes, rounded up for each of the two parts) plus the envelope; it is not a second figure of the
/// bound. MARKED GUESS: the two member names, the wire shape the protocol names none of.
public sealed interface RecordBound {
    long STORED_LIMIT = 16L<< 20;
    String RECORD_FIELD = "record_b64";
    String ARCHIVE_FIELD = "archive_b64";
    /// Each of the two base64 parts rounds its length up to a multiple of four: at most three characters each, four as slack.
    long ROUNDING_SLACK = 2 * 4;

    /// The cap of the encoded body: what an upload of exactly `STORED_LIMIT` stored bytes encodes to, in the worst split of the two parts.
    static long encodedLimit() {
        return Math.ceilDiv(4 * STORED_LIMIT, 3) + ROUNDING_SLACK + envelope().length();
    }

    /// The body with both parts empty: the JSON around the two base64 strings.
    private static String envelope() {
        return "{\"" + RECORD_FIELD + "\":\"\",\"" + ARCHIVE_FIELD + "\":\"\"}";
    }

    record unused() implements RecordBound {}
}
