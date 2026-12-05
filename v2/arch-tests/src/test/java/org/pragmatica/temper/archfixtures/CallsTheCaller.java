package org.pragmatica.temper.archfixtures;

/// Control: calls the caller of a reader, two hops from the literal; not a site (one hop only).
public final class CallsTheCaller {
    public static Object readAgain() {
        return CallsMeminfoReader.read();
    }
}
