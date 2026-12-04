package org.pragmatica.temper.archfixtures;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.io.IOException;

/// Failure input (C-WP9-TERMS E4): the path is the `terms/<host>.toml` concatenation recipe, not one literal.
public final class HashesTomlUnderTerms {
    public static byte[] digest(String host) throws IOException, NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of("terms/" + host + ".toml")));
    }
}
