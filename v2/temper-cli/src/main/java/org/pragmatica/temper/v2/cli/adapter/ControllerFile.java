package org.pragmatica.temper.v2.cli.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;


/// The controller's url and key, read from a file only its owner can read (C-V2-KEY, #300; the `with-hcloud` pattern: the
/// secret reaches the one process that reads it, never an environment a lane inherits). MARKED GUESS: the file is
/// `$HOME/.config/temper/controller` and holds the lines `url=…`, `key=…` and, for an https url, `pin=…` (the SHA-256 of the controller's certificate; blank values count as absent; other lines are
/// ignored; the first of a repeated name wins).
///
/// Codes: no file, no url or a link `ControllerLink` refuses is usage (30) and no key is auth (31), as when they were environment variables. A file the CLI
/// will not trust is auth (31), not usage: the arguments are fine, it is the credential that cannot be used, and the fix is the
/// key holder's (chmod 600, chown, replace the link), the same party a missing key sends the reader to. Untrusted means any
/// group or world permission bit, not a regular file (a symlink, even to a safe file, or a directory), or an owner other than
/// the invoking uid. The mode, type and owner are read without following a link, and the read itself opens with
/// `NOFOLLOW_LINKS`, so a link swapped in between is refused at open. GAP: a regular file replaced between the check and the
/// open is not detected (the JDK has no fstat on an open channel); the directory holding it is the owner's own.
public record ControllerFile(ControllerLink link, String key) {
    public static final String RELATIVE = ".config/temper/controller";
    private static final int TYPE_MASK = 0170000;
    private static final int REGULAR = 0100000;
    private static final int GROUP_OR_WORLD = 0077;

    /// The link and key at `path`, which must be safe for `uid` to trust.
    static Result<ControllerFile> read(Path path, long uid) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS)
               ? trusted(path, uid).flatMap(ControllerFile::parsed)
               : Refusal.usage("no controller file at " + path + " (lines url=... and key=..., mode 0600)").result();
    }

    private static Result<Path> trusted(Path path, long uid) {
        return Result.lift(thrown -> Refusal.auth("cannot read the attributes of " + path + ": " + thrown.getMessage()),
                           () -> Files.readAttributes(path, "unix:mode,uid", LinkOption.NOFOLLOW_LINKS))
                     .flatMap(attributes -> checked(path,
                                                    ((Number) attributes.get("mode")).intValue(),
                                                    ((Number) attributes.get("uid")).longValue(),
                                                    uid));
    }

    private static Result<Path> checked(Path path, int mode, long owner, long uid) {
        if ((mode & TYPE_MASK) != REGULAR) {
            return Refusal.auth(path + " is not a regular file (a symlink or a directory is refused)").result();
        }

        if ((mode & GROUP_OR_WORLD) != 0) {
            return Refusal.auth(path
                               + " has group or world permissions (mode " + String.format("%04o", mode & 07777)
                               + "); chmod 600 it").result();
        }

        if (owner != uid) {
            return Refusal.auth(path + " is owned by uid " + owner + ", not the invoking uid " + uid).result();
        }

        return Result.success(path);
    }

    private static Result<ControllerFile> parsed(Path path) {
        return Result.lift(thrown -> Refusal.auth("cannot read " + path + ": " + thrown.getMessage()),
                           () -> {
                               try (var in = Files.newInputStream(path,
                                                                  StandardOpenOption.READ,
                                                                  LinkOption.NOFOLLOW_LINKS)) {
                               return new String(in.readAllBytes(),
                                                 StandardCharsets.UTF_8);
                           }
                           })
                     .map(ControllerFile::lines)
                     .flatMap(lines -> fromLines(lines, path));
    }

    private static Result<ControllerFile> fromLines(Map<String, String> lines, Path path) {
        return named(lines, "url", Refusal::usage, path).flatMap(url -> linked(url, lines, path))
                    .flatMap(link -> withKey(lines, path, link));
    }

    private static Result<ControllerLink> linked(String url, Map<String, String> lines, Path path) {
        return ControllerLink.controllerLink(url, present(lines, "pin")).mapError(cause -> Refusal.usage(path
                                                                                                        + ": " + cause.message()));
    }

    private static Result<ControllerFile> withKey(Map<String, String> lines, Path path, ControllerLink link) {
        return named(lines, "key", Refusal::auth, path).flatMap(key -> headerSafe(key, path))
                    .map(key -> new ControllerFile(link, key));
    }

    /// v302 F1: a key goes into the X-API-Key header, whose builder throws an exception quoting the value for a control
    /// character. A key is printable ASCII without spaces (every temper-keys key is), refused here without the value.
    private static Result<String> headerSafe(String key, Path path) {
        return key.chars()
                  .allMatch(ControllerFile::printableAscii)
               ? Result.success(key)
               : Refusal.auth("the key in " + path + " holds a character outside printable ASCII (value not shown)").result();
    }

    private static boolean printableAscii(int c) {
        return c > 0x20 && c < 0x7F;
    }

    private static Map<String, String> lines(String text) {
        return text.lines()
                   .filter(line -> line.indexOf('=') > 0)
                   .collect(Collectors.toMap(line -> line.substring(0,
                                                                    line.indexOf('='))
                                                         .strip(),
                                             line -> line.substring(line.indexOf('=') + 1)
                                                         .strip(),
                                             (first, _) -> first));
    }

    private static Result<String> named(Map<String, String> lines,
                                        String name,
                                        Function<String, Refusal> refusal,
                                        Path path) {
        return present(lines, name).toResult(refusal.apply("no " + name + " in " + path + " (a line " + name + "=...)"));
    }

    private static Option<String> present(Map<String, String> lines, String name) {
        return Option.option(lines.get(name)).filter(value -> !value.isBlank());
    }

    /// v302 N2: the key is never printed.
    @Override
    public String toString() {
        return "ControllerFile[url=" + link.url() + ", key=<redacted>]";
    }
}
