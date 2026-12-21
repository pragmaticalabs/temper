package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Result;


/// The project-selection-without-`-am` refusal (#372, ruling C-372b). Under v2 every job starts with an empty Maven repository, so any
/// selection of projects (`-pl`/`--projects`, `-rf`/`--resume-from`, in the separate, attached and `=` spellings, repeated or not) can
/// resolve the modules it does not select only when `-am`/`--also-make` builds them in that job; without it the run sits in the queue
/// and dies in seconds. This is an argv check: no pom is read, Maven's reactor resolution is not re-implemented. A whole-reactor build
/// (no selector) passes; `--tests` exempts nothing.
/// MARKED GUESS (for the CTO): an exclusion-only selection such as `-pl !a` counts as a selection and needs `-am`; the check also runs for
/// `exec`, whose argv is taken to be a Maven command line when it carries these selectors; there is no override flag, because an empty
/// repository leaves no artifact for one to name.
public sealed interface ReactorCheck {
    Set<String> ALSO_MAKE = Set.of("-am", "--also-make");
    List<String> SELECTORS = List.of("-pl", "--projects", "-rf", "--resume-from");

    /// The command as given when it is a whole-reactor build or carries `-am`/`--also-make`; a usage refusal naming the fix otherwise.
    static Result<List<String>> check(String kind, List<String> command) {
        return selects(command) && command.stream()
                                          .noneMatch(ALSO_MAKE::contains)
               ? Refusal.usage(kind
                              + ": the Maven arguments select projects (" + String.join("/", SELECTORS)
                              + ") without -am; every job starts with an empty Maven repository, so the modules the selection depends on"
                              + " are not there unless the job builds them: add -am (or --also-make)").<List<String>> result()
               : Result.success(command);
    }

    /// True when the arguments select projects or a resume point, in any spelling.
    static boolean selects(List<String> command) {
        return command.stream()
                      .anyMatch(ReactorCheck::selector);
    }

    private static boolean selector(String token) {
        return SELECTORS.stream().anyMatch(name -> token.equals(name) || token.startsWith(name) && isAttached(name,
                                                                                                              token));
    }

    /// `--projects=x` and `--resume-from=x` carry `=`; `-plx` and `-rfx` are attached; `--projectsx` is some other flag.
    private static boolean isAttached(String name, String token) {
        return name.startsWith("--")
               ? token.charAt(name.length()) == '='
               : token.length() > name.length();
    }

    record unused() implements ReactorCheck {}
}
