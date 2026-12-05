package org.pragmatica.temper.archfixtures;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/// Control (C-WP9-TERMS E4): hashes, but names no terms path (the ledger md5 is of this shape). Must stay green.
public final class HashesSomethingElse {
    public static byte[] digest(byte[] content) throws NoSuchAlgorithmException {
        return MessageDigest.getInstance("MD5").digest(content);
    }
}
