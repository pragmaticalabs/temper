package org.pragmatica.temper.archfixtures;

/// Failure input (C-V209-ACCEPT L1): the way the tally once spelled a test id, `classname + "#" + name`.
public final class JoinsAnIdWithAHash {
    public String id(String className, String name) {
        return className + "#" + name;
    }
}
