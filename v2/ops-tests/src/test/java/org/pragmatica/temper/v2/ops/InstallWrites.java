package org.pragmatica.temper.v2.ops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;


/// The installers' one write table, ops/v2/lib/install-writes (C-V276-R3 1), as the coverage enforcer reads it: a host path is covered when a row names it,
/// a `tree` row holds it, or it is an ancestor of a row (drift-read's s3 reads every row's ancestors through its one chain walk). `<T>` matches one name.
public final class InstallWrites {
    public static final Path TABLE = Path.of("..", "..", "ops", "v2", "lib", "install-writes").toAbsolutePath().normalize();

    record Row(Pattern path, boolean tree, String text) {
        static Row row(String path, String kind) {
            return new Row(Pattern.compile(Pattern.quote(path).replace("<T>", "\\E[^/]+\\Q")), kind.equals("tree"), path);
        }
    }

    private InstallWrites() {}

    static List<Row> rows() throws IOException {
        var out = new ArrayList<Row>();

        for (var line : Files.readAllLines(TABLE)) {
            var cols = line.split("#", 2)[0].trim().split("\\s+");

            if (cols.length == 3) {
                out.add(Row.row(cols[0], cols[1]));
            }
        }
        return out;
    }

    /// the installer's `<path> <tree|top>` rows for one installer name (third column)
    public static List<String> rowsOf(String installer) throws IOException {
        var out = new ArrayList<String>();

        for (var line : Files.readAllLines(TABLE)) {
            var cols = line.split("#", 2)[0].trim().split("\\s+");

            if (cols.length == 3 && List.of(cols[2].split(",")).contains(installer)) {
                out.add(cols[0]);
            }
        }
        return out;
    }

    /// the host paths (absolute, `/etc/...`) that no row covers, sorted
    public static List<String> uncovered(Collection<String> paths) throws IOException {
        var rows = rows();
        var out = new TreeSet<String>();

        for (var path : paths) {
            if (rows.stream().noneMatch(r -> covers(r, path))) {
                out.add(path);
            }
        }
        return List.copyOf(out);
    }

    private static boolean covers(Row row, String path) {
        return row.path().matcher(path).matches() || (row.tree() && prefixOf(row, path)) || ancestorOf(path, row.text());
    }

    private static boolean prefixOf(Row row, String path) {
        var m = row.path().matcher(path);

        return m.lookingAt() && path.length() > m.end() && path.charAt(m.end()) == '/';
    }

    private static boolean ancestorOf(String path, String row) {
        return path.equals("/") || row.startsWith(path + "/");
    }

    /// every path under `root` (as a host path) with what a write changes: a link's target, a file's size, mtime and mode, a directory's mode
    public static Map<String, String> snapshot(Path root) throws IOException {
        var out = new TreeMap<String, String>();

        try (var all = Files.walk(root)) {
            for (var p : (Iterable<Path>) all::iterator) {
                out.put("/" + root.relativize(p), describe(p));
            }
        }
        return out;
    }

    private static String describe(Path p) throws IOException {
        if (Files.isSymbolicLink(p)) {
            return "-> " + Files.readSymbolicLink(p);
        }
        var mode = PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS));

        return Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
               ? "dir " + mode
               : "file " + Files.size(p) + " " + Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS).toMillis() + " " + mode;
    }

    /// the host paths written between two snapshots: created, changed or removed
    public static List<String> written(Map<String, String> before, Map<String, String> after) {
        var out = new TreeSet<String>();

        after.keySet().stream().filter(k -> !after.get(k).equals(before.get(k))).forEach(out::add);
        before.keySet().stream().filter(k -> !after.containsKey(k)).forEach(out::add);
        return List.copyOf(out);
    }
}
