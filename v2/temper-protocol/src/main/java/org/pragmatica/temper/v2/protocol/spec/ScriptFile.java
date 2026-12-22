package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Malformed;


/// The one rule for the file a `script` ticket runs (#550): a regular file of the submitted commit, named by its path from the repository's root. `path` and `arguments` read the
/// spec's text alone; `listing` reads what `git <listingCommand>` printed, so the CLI at submit and the agent before the run ask the commit the same question and refuse
/// the same file in the same words. Nothing here starts a process.
public sealed interface ScriptFile {
    String FIELD = "args";
    /// `<mode> <type> <object>\t<path>`: one entry of `git ls-tree -z`.
    Pattern ENTRY = Pattern.compile("^(\\d{6}) \\w+ [0-9a-f]+\\t(.+)$", Pattern.DOTALL);

    /// Why the commit's entry at the path is no script.
    enum Problem {
        ABSENT("script-absent"),
        SYMLINK("script-symlink"),
        DIRECTORY("script-directory"),
        SUBMODULE("script-submodule");
        private final String text;
        Problem(String text) {
            this.text = text;
        }
        /// The name the cause's message gives.
        @Override
        public String toString() {
            return text;
        }
    }

    /// The commit holds no regular file at `path`.
    record Unusable(Problem problem, String path, String message) implements Cause {
        public Unusable(Problem problem, String path, String message) {
            this.problem = problem;
            this.path = path;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<Unusable, Problem, String> FACTORY = Causes.forTwoValues("%s: %s", Unusable::new);

        public static Unusable unusable(Problem problem, String path) {
            return FACTORY.apply(problem, path);
        }
    }

    /// The arguments of a `script` spec: the path of its file, then its argv, none of them with a control character (MARKED GUESS: a NUL ends an argv token early and no store takes it).
    static Result<List<String>> arguments(List<String> args) {
        return Verify.ensure(args,
                             listed -> !listed.isEmpty(),
                             malformed("a script names the file it runs"))
                     .flatMap(listed -> path(listed.getFirst()))
                     .map(_ -> args)
                     .filter(malformed("a script argument has no control character"),
                             listed -> listed.stream()
                                             .noneMatch(ScriptFile::hasControl));
    }

    /// A path from the repository's root, written one way only: relative, no empty, `.` or `..` segment, no leading `-`, no whitespace or control character (MARKED GUESS: `./x` is refused, not read as `x`).
    static Result<String> path(String raw) {
        return Verify.ensure(raw,
                             ScriptFile::plainPath,
                             malformed("script path '" + raw
                                      + "' is not a relative path in the commit (no absolute path, '.', '..' or empty segment, leading '-', whitespace or control character)"));
    }

    /// The arguments of `git` that print the entry of `sha` at `path`, the path read literally, from the root whatever the working directory.
    static List<String> listingCommand(String sha, String path) {
        return List.of("--literal-pathspecs", "ls-tree", "-z", "--full-tree", sha, "--", path);
    }

    /// `path`, when `printed` (the output of `listingCommand`) holds exactly its entry and that is a regular file. A path that runs through a symlink or a submodule
    /// lists nothing, so it is absent.
    static Result<String> listing(String path, String printed) {
        var entries = Stream.of(printed.split("\0"))
                            .map(ENTRY::matcher)
                            .filter(entry -> entry.matches() && entry.group(2)
                                                                     .equals(path))
                            .map(entry -> entry.group(1))
                            .toList();

        return entries.size() == 1
               ? regular(path, entries.getFirst())
               : Unusable.unusable(Problem.ABSENT, path).result();
    }

    /// Every mode git gives a regular file starts with `100` (`100644`, `100755`, and `100664` of old commits).
    private static Result<String> regular(String path, String mode) {
        return switch (mode.substring(0, 3)) {
            case "100" -> Result.success(path);
            case "120" -> Unusable.unusable(Problem.SYMLINK, path).result();
            case "040" -> Unusable.unusable(Problem.DIRECTORY, path).result();
            case "160" -> Unusable.unusable(Problem.SUBMODULE, path).result();
            default -> Unusable.unusable(Problem.ABSENT, path).result();
        };
    }

    private static boolean plainPath(String raw) {
        return ! raw.startsWith("-")
               && raw.chars()
                     .noneMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))
               && Stream.of(raw.split("/", -1)).noneMatch(segment -> segment.isEmpty() || segment.equals(".") || segment.equals(".."));
    }

    private static boolean hasControl(String text) {
        return text.chars()
                   .anyMatch(Character::isISOControl);
    }

    private static Malformed malformed(String reason) {
        return Malformed.malformed(FIELD, reason);
    }

    record unused() implements ScriptFile {}
}
