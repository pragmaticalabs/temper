package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.temper.v2.cli.github.GitHub;


/// What the gate verbs run against: the base branch the repository's pull requests must target (G4), GitHub for that one repository and the
/// controller's accepts.
public record Gateway(String base, GitHub github, Accepts accepts) {
    public static Gateway gateway(String base, GitHub github, Accepts accepts) {
        return new Gateway(base, github, accepts);
    }
}
