package org.pragmatica.temper.v2.temperd.rows;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.HostName;


/// The builder keys on the `host_keys` table, and the only code that holds SQL over it. A row holds either a key or a pending code (V018), as
/// hashes. Every statement is one read or one write; the clock of a code is the database's.
public sealed interface HostKeys {
    /// The new code replaces whatever the row held, a key included.
    String ISSUE = "INSERT INTO host_keys(host, code_sha256, code_expires_at) VALUES (?, ?, now() + interval '1 hour')"
                 + " ON CONFLICT (host) DO UPDATE SET key_sha256 = NULL, code_sha256 = EXCLUDED.code_sha256,"
                 + " code_expires_at = EXCLUDED.code_expires_at";

    /// A repeat with the key already stored changes nothing and counts one row: the retry of an enrolment whose answer was lost.
    String ENROL = "UPDATE host_keys SET key_sha256 = ?, code_sha256 = NULL, code_expires_at = NULL WHERE host = ?"
                 + " AND ((code_sha256 = ? AND code_expires_at > now()) OR key_sha256 = ?)";

    String STATE = "SELECT COALESCE(h.state, 'NEW') AS state FROM host_keys k LEFT JOIN hosts h ON h.name = k.host"
                 + " WHERE k.host = ? AND k.key_sha256 = ?";

    /// Locks the row whatever it holds, so an enrolment under way ends before the answer, and none can spend the old code after it.
    String HELD = "SELECT key_sha256 IS NOT NULL AS held FROM host_keys WHERE host = ? FOR UPDATE";
    String FORGET = "DELETE FROM host_keys WHERE host = ?";

    /// Stores the code for one hour (MARKED GUESS: long enough to set a machine up by hand, short enough to lose).
    static Promise<Unit> issue(SqlConnector transaction, HostCredential code) {
        return transaction.update(ISSUE,
                                  code.host().text(),
                                  code.sha256())
                          .map(_ -> Unit.unit());
    }

    /// Spends the code on the key; false when the code is not the host's, was used or has expired.
    static Promise<Boolean> enrol(SqlConnector connector, HostCredential code, String keySha256) {
        return connector.update(ENROL,
                                keySha256,
                                code.host().text(),
                                code.sha256(),
                                keySha256)
                        .map(count -> count == 1);
    }

    /// The state of the host whose key this is (`NEW` before its first poll), none when it is no host's key.
    static Promise<Option<String>> state(SqlConnector connector, String host, String keySha256) {
        return connector.queryOptional(STATE, row -> row.getString("state"), host, keySha256);
    }

    /// Whether the host holds a key (a pending code is none).
    static Promise<Boolean> held(SqlConnector transaction, HostName host) {
        return transaction.queryOptional(HELD,
                                         row -> row.getBoolean("held"),
                                         host.text())
                          .map(found -> found.or(false));
    }

    static Promise<Unit> forget(SqlConnector transaction, HostName host) {
        return transaction.update(FORGET,
                                  host.text())
                          .map(_ -> Unit.unit());
    }

    record unused() implements HostKeys {}
}
