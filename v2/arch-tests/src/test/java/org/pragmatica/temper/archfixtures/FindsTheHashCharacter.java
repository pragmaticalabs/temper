package org.pragmatica.temper.archfixtures;

/// Failure input (C-V209-ACCEPT L1): a test id taken apart at the `#` character, no string constant in sight.
public final class FindsTheHashCharacter {
    public int separator(String id) {
        return id.indexOf('#');
    }
}
