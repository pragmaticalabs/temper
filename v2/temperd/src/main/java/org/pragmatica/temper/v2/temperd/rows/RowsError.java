package org.pragmatica.temper.v2.temperd.rows;

import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Functions.Fn3;
import org.pragmatica.lang.utils.Causes;


/// The failures of the shared row decoders ([TicketRows], [HostRows]); each one is also the HTTP answer it names, whichever
/// slice read the row.
public sealed interface RowsError extends HttpError {
    /// The 500 of a stored row the decoders cannot read back as a ticket or a host: the database holds what no write of this
    /// application produces. The table, the row's key and the reason stay components.
    record CorruptRow(String table, String key, String reason, String message) implements RowsError {
        static final Fn3<CorruptRow, String, String, String> FACTORY = Causes.forThreeValues("Corrupt row %s/%s: %s",
                                                                                             CorruptRow::new);

        public static CorruptRow corruptRow(String table, String key, String reason) {
            return FACTORY.apply(table, key, reason);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }
}
