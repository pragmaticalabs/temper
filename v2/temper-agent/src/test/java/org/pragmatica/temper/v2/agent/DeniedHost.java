package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.function.Supplier;

import org.pragmatica.lang.Result;

import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// The denial of C-S2-HOSTREAD's failure input: a file or directory with its permissions removed, so what is behind it is
/// there and cannot be seen or read. The window's reads use it to pin that "cannot see" is `Unreadable` and never absent.
final class DeniedHost {
    private DeniedHost() {}

    /// Runs the action with the permissions of `denied` removed, then restores them. Skipped where the denial does not bite
    /// (root, an ACL): `probe` is a path that must then be unreachable (the denied file itself, or something under the
    /// denied directory).
    static <T> T denied(Path denied, Path probe, Supplier<T> action) {
        Set<PosixFilePermission> before = permissions(denied);

        try {
            Files.setPosixFilePermissions(denied, PosixFilePermissions.fromString("---------"));
            assumeTrue(!reachable(probe), "chmod 000 does not stop this user from reaching " + probe);

            return action.get();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            restore(denied, before);
        }
    }

    /// Runs the action with `dir` traversable but not listable (execute only): a file under it that is named is still read, its subdirectories cannot be listed. Skipped where that does not hold (root, an ACL): `readable` must
    /// still open and `dir` must not list.
    static <T> T listingDenied(Path dir, Path readable, Supplier<T> action) {
        Set<PosixFilePermission> before = permissions(dir);

        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("--x------"));
            assumeTrue(reachable(readable) && !reachable(dir), "execute-only does not deny listing and keep naming for this user on " + dir);

            return action.get();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            restore(dir, before);
        }
    }

    static String message(Result<?> result) {
        return result.fold(cause -> cause.message(),
                           value -> "success " + value);
    }

    private static Set<PosixFilePermission> permissions(Path path) {
        try {
            return Files.getPosixFilePermissions(path);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean reachable(Path probe) {
        try {
            open(probe);

            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static void open(Path probe) throws IOException {
        if (Files.isDirectory(probe)) {
            Files.newDirectoryStream(probe).close();
        } else {
            Files.newInputStream(probe).close();
        }
    }

    private static void restore(Path path, Set<PosixFilePermission> before) {
        try {
            Files.setPosixFilePermissions(path, before);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
