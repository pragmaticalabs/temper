package org.pragmatica.temper.v2.agent;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.StandardOpenOption;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.nio.file.spi.FileSystemProvider;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/// A delegating file system: every `Path` made from `wrap(root, tape)` is a view of the real path, and every operation the production code does through it (a `Files.*` call on the path, or on a path derived from it:
/// `resolve`, a child of a listing) goes to the real file system and is noted on the tape when it is under the watched directory. Nothing is simulated: the files are the real ones, the tape only counts what the
/// code asked of the file system, whichever object asked (the poll's own thread, the sweep, the upload and collection workers). A listing is a `newDirectoryStream`, an open is a channel opened for reading, a stat is
/// an attribute read or an access check.
final class CountingFileSystem {
    enum Kind {
        LIST,
        OPEN,
        STAT
    }

    /// One thing the code asked of the file system, `worker` when a `temper-agent-*` background thread asked.
    record Access(Kind kind, boolean worker, String path) {}

    /// What was asked under `watched`, in order.
    static final class Tape {
        private final Path watched;
        private final ConcurrentLinkedQueue<Access> events = new ConcurrentLinkedQueue<>();
        private final Set<Thread> workers = java.util.concurrent.ConcurrentHashMap.newKeySet();

        Tape(Path watched) {
            this.watched = watched.toAbsolutePath().normalize();
        }

        Path watched() {
            return watched;
        }

        void note(Kind kind, Path real) {
            var path = real.toAbsolutePath().normalize();

            if (!path.startsWith(watched)) {
                return;
            }
            var thread = Thread.currentThread();
            var worker = thread.getName().startsWith("temper-agent-");

            if (worker) {
                workers.add(thread);
            }
            events.add(new Access(kind, worker, path.toString()));
        }

        int size() {
            return events.size();
        }

        int workerSize() {
            return (int) events.stream().filter(Access::worker).count();
        }

        /// The workers that asked something of this tape.
        boolean workersIdle() {
            return workers.stream().allMatch(thread -> thread.getState() == Thread.State.WAITING || thread.getState() == Thread.State.TIMED_WAITING || thread.getState() == Thread.State.TERMINATED);
        }

        List<Access> since(int mark) {
            return events.stream().skip(mark).toList();
        }

        /// How deep `path` is under the watched directory: 0 the directory itself, 1 a ticket's directory, 2 a file of a ticket.
        int depth(String path) {
            var given = Path.of(path);

            return given.equals(watched)
                   ? 0
                   : watched.relativize(given).getNameCount();
        }
    }

    private CountingFileSystem() {}

    /// `real` and everything derived from it, counted on `tape`.
    static Path wrap(Path real, Tape tape) {
        var provider = new Provider(tape);
        var system = new CountedSystem(provider, real.getFileSystem());

        return system.wrap(real);
    }

    static Path unwrap(Path path) {
        return path instanceof Wrapped wrapped
               ? wrapped.real
               : path;
    }

    private static boolean reading(Set<? extends OpenOption> options) {
        return options.contains(StandardOpenOption.READ) || !(options.contains(StandardOpenOption.WRITE) || options.contains(StandardOpenOption.APPEND));
    }

    private static final class CountedSystem extends FileSystem {
        private final Provider provider;
        private final FileSystem real;

        private CountedSystem(Provider provider, FileSystem real) {
            this.provider = provider;
            this.real = real;
            provider.system = this;
        }

        Path wrap(Path path) {
            return path == null
                   ? null
                   : new Wrapped(this, path);
        }

        @Override
        public FileSystemProvider provider() {
            return provider;
        }

        @Override
        public void close() throws IOException {
            real.close();
        }

        @Override
        public boolean isOpen() {
            return real.isOpen();
        }

        @Override
        public boolean isReadOnly() {
            return real.isReadOnly();
        }

        @Override
        public String getSeparator() {
            return real.getSeparator();
        }

        @Override
        public Iterable<Path> getRootDirectories() {
            var roots = new ArrayList<Path>();

            real.getRootDirectories().forEach(root -> roots.add(wrap(root)));
            return roots;
        }

        @Override
        public Iterable<FileStore> getFileStores() {
            return real.getFileStores();
        }

        @Override
        public Set<String> supportedFileAttributeViews() {
            return real.supportedFileAttributeViews();
        }

        @Override
        public Path getPath(String first, String... more) {
            return wrap(real.getPath(first, more));
        }

        @Override
        public PathMatcher getPathMatcher(String syntaxAndPattern) {
            var matcher = real.getPathMatcher(syntaxAndPattern);

            return path -> matcher.matches(unwrap(path));
        }

        @Override
        public UserPrincipalLookupService getUserPrincipalLookupService() {
            return real.getUserPrincipalLookupService();
        }

        @Override
        public WatchService newWatchService() throws IOException {
            return real.newWatchService();
        }
    }

    private static final class Provider extends FileSystemProvider {
        private final Tape tape;
        private CountedSystem system;

        private Provider(Tape tape) {
            this.tape = tape;
        }

        private static FileSystemProvider real(Path path) {
            return unwrap(path).getFileSystem().provider();
        }

        @Override
        public String getScheme() {
            return "counting";
        }

        @Override
        public FileSystem newFileSystem(URI uri, Map<String, ?> env) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileSystem getFileSystem(URI uri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Path getPath(URI uri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SeekableByteChannel newByteChannel(Path path, Set<? extends OpenOption> options, FileAttribute<?>... attributes) throws IOException {
            if (reading(options)) {
                tape.note(Kind.OPEN, unwrap(path));
            }
            return Files.newByteChannel(unwrap(path), options, attributes);
        }

        @Override
        public FileChannel newFileChannel(Path path, Set<? extends OpenOption> options, FileAttribute<?>... attributes) throws IOException {
            if (reading(options)) {
                tape.note(Kind.OPEN, unwrap(path));
            }
            return FileChannel.open(unwrap(path), options, attributes);
        }

        @Override
        public DirectoryStream<Path> newDirectoryStream(Path dir, DirectoryStream.Filter<? super Path> filter) throws IOException {
            tape.note(Kind.LIST, unwrap(dir));
            var stream = Files.newDirectoryStream(unwrap(dir), entry -> filter.accept(system.wrap(entry)));

            return new DirectoryStream<>() {
                @Override
                public Iterator<Path> iterator() {
                    var entries = stream.iterator();

                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return entries.hasNext();
                        }

                        @Override
                        public Path next() {
                            return system.wrap(entries.next());
                        }
                    };
                }

                @Override
                public void close() throws IOException {
                    stream.close();
                }
            };
        }

        @Override
        public void createDirectory(Path dir, FileAttribute<?>... attributes) throws IOException {
            Files.createDirectory(unwrap(dir), attributes);
        }

        @Override
        public void delete(Path path) throws IOException {
            Files.delete(unwrap(path));
        }

        @Override
        public void copy(Path source, Path target, CopyOption... options) throws IOException {
            Files.copy(unwrap(source), unwrap(target), options);
        }

        @Override
        public void move(Path source, Path target, CopyOption... options) throws IOException {
            Files.move(unwrap(source), unwrap(target), options);
        }

        @Override
        public boolean isSameFile(Path one, Path other) throws IOException {
            return Files.isSameFile(unwrap(one), unwrap(other));
        }

        @Override
        public boolean isHidden(Path path) throws IOException {
            return Files.isHidden(unwrap(path));
        }

        @Override
        public FileStore getFileStore(Path path) throws IOException {
            return Files.getFileStore(unwrap(path));
        }

        @Override
        public void checkAccess(Path path, AccessMode... modes) throws IOException {
            tape.note(Kind.STAT, unwrap(path));
            real(path).checkAccess(unwrap(path), modes);
        }

        @Override
        public <V extends FileAttributeView> V getFileAttributeView(Path path, Class<V> type, LinkOption... options) {
            // Counted as a stat when the view is taken (C-V2-TICKET-SCAN-2, v259): a poll that moved its stats onto attribute views must not look cheaper.
            tape.note(Kind.STAT, unwrap(path));
            return real(path).getFileAttributeView(unwrap(path), type, options);
        }

        @Override
        public <A extends BasicFileAttributes> A readAttributes(Path path, Class<A> type, LinkOption... options) throws IOException {
            tape.note(Kind.STAT, unwrap(path));
            return real(path).readAttributes(unwrap(path), type, options);
        }

        @Override
        public Map<String, Object> readAttributes(Path path, String attributes, LinkOption... options) throws IOException {
            tape.note(Kind.STAT, unwrap(path));
            return real(path).readAttributes(unwrap(path), attributes, options);
        }

        @Override
        public void setAttribute(Path path, String attribute, Object value, LinkOption... options) throws IOException {
            real(path).setAttribute(unwrap(path), attribute, value, options);
        }

        @Override
        public Path readSymbolicLink(Path link) throws IOException {
            return system.wrap(Files.readSymbolicLink(unwrap(link)));
        }

        @Override
        public void createSymbolicLink(Path link, Path target, FileAttribute<?>... attributes) throws IOException {
            Files.createSymbolicLink(unwrap(link), unwrap(target), attributes);
        }

        @Override
        public void createLink(Path link, Path existing) throws IOException {
            Files.createLink(unwrap(link), unwrap(existing));
        }
    }

    private static final class Wrapped implements Path {
        private final CountedSystem system;
        private final Path real;

        private Wrapped(CountedSystem system, Path real) {
            this.system = system;
            this.real = real;
        }

        @Override
        public FileSystem getFileSystem() {
            return system;
        }

        @Override
        public boolean isAbsolute() {
            return real.isAbsolute();
        }

        @Override
        public Path getRoot() {
            return system.wrap(real.getRoot());
        }

        @Override
        public Path getFileName() {
            return system.wrap(real.getFileName());
        }

        @Override
        public Path getParent() {
            return system.wrap(real.getParent());
        }

        @Override
        public int getNameCount() {
            return real.getNameCount();
        }

        @Override
        public Path getName(int index) {
            return system.wrap(real.getName(index));
        }

        @Override
        public Path subpath(int beginIndex, int endIndex) {
            return system.wrap(real.subpath(beginIndex, endIndex));
        }

        @Override
        public boolean startsWith(Path other) {
            return real.startsWith(unwrap(other));
        }

        @Override
        public boolean endsWith(Path other) {
            return real.endsWith(unwrap(other));
        }

        @Override
        public Path normalize() {
            return system.wrap(real.normalize());
        }

        @Override
        public Path resolve(Path other) {
            return system.wrap(real.resolve(unwrap(other)));
        }

        @Override
        public Path resolve(String other) {
            return system.wrap(real.resolve(other));
        }

        @Override
        public Path resolveSibling(Path other) {
            return system.wrap(real.resolveSibling(unwrap(other)));
        }

        @Override
        public Path resolveSibling(String other) {
            return system.wrap(real.resolveSibling(other));
        }

        @Override
        public Path relativize(Path other) {
            return system.wrap(real.relativize(unwrap(other)));
        }

        @Override
        public URI toUri() {
            return real.toUri();
        }

        @Override
        public Path toAbsolutePath() {
            return system.wrap(real.toAbsolutePath());
        }

        @Override
        public Path toRealPath(LinkOption... options) throws IOException {
            return system.wrap(real.toRealPath(options));
        }

        @Override
        public File toFile() {
            return real.toFile();
        }

        @Override
        public WatchKey register(WatchService watcher, WatchEvent.Kind<?>[] events, WatchEvent.Modifier... modifiers) throws IOException {
            return real.register(watcher, events, modifiers);
        }

        @Override
        public int compareTo(Path other) {
            return real.compareTo(unwrap(other));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Wrapped wrapped && real.equals(wrapped.real);
        }

        @Override
        public int hashCode() {
            return real.hashCode();
        }

        @Override
        public String toString() {
            return real.toString();
        }
    }
}
