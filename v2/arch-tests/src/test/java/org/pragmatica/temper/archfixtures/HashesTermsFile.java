package org.pragmatica.temper.archfixtures;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.io.IOException;

/// Failure input (C-WP9-TERMS E4): hashes the terms file itself, the job that belongs to `temper-terms sha256` alone.
public final class HashesTermsFile {
    static final String TERMS = "/etc/temper/terms";

    public static byte[] digest() throws IOException, NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(TERMS)));
    }
}
