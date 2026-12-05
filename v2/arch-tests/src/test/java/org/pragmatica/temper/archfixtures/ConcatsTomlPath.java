package org.pragmatica.temper.archfixtures;

/// Failure input: builds `terms/<host>.toml`; the literal parts reach the class file as one concatenation recipe.
public final class ConcatsTomlPath {
    public static String path(String host) {
        return "terms/" + host + ".toml";
    }
}
