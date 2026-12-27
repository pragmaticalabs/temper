package org.pragmatica.temper.v2.temperd.rows;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.stream.Collectors;
import java.util.stream.Stream;


/// The builder keys of the tests: the same key for the same host every time, stored as an enrolment leaves it.
public interface TestHostKey {
    static String key(String host) {
        return host + "." + sha256(host);
    }

    /// The hash a `host_keys` row holds of `text`.
    static String sha256(String text) {
        return Sha256.hex(text.getBytes(StandardCharsets.UTF_8)).unwrap();
    }

    /// Stores the keys of `hosts`; a host that has a row keeps it (a controller started again over the same database).
    static void insert(String jdbcUrl, String... hosts) throws SQLException {
        var rows = Stream.of(hosts)
                         .map(host -> "('" + host + "', '" + sha256(key(host)) + "')")
                         .collect(Collectors.joining(", "));

        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statement = connection.createStatement()) {
            statement.execute("INSERT INTO host_keys(host, key_sha256) VALUES " + rows + " ON CONFLICT DO NOTHING");
        }
    }
}
