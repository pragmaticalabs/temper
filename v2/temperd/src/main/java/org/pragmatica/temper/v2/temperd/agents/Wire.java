package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// The one JSON mapper of this module (the protocol's: snake_case, `Option` as the value or absent), and the read of a nullable
/// JSON column. A nullable column arrives as `''`: `COALESCE(<column>::text, '')` in the SELECT, because the JDBC accessor of the
/// frozen Terra reads a SQL NULL string as `''` and refuses a NULL number.
sealed interface Wire {
    JsonMapper MAPPER = ProtocolJson.mapper();

    static <T> Result<Option<T>> optional(String text, Class<T> type) {
        return Verify.Is.present(text)
               ? MAPPER.readString(text, type).map(Option::some)
               : Result.success(Option.none());
    }

    record unused() implements Wire {}
}
