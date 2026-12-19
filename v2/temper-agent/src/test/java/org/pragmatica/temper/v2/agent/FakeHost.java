package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;

/// A fake host: files under a temp root, written at the paths the kernel uses.
final class FakeHost {
    private final Path root;

    private FakeHost(Path root) {
        this.root = root;
    }

    static FakeHost under(Path root) {
        return new FakeHost(root);
    }

    HostFiles files() {
        return HostAdapters.rootedFiles(root);
    }

    /// Whether the read failed as `Unreadable` (not wrapped, not another kind of failure).
    static <T> boolean isUnreadable(Result<T> read) {
        return read.fold(cause -> cause instanceof Unreadable, _ -> false);
    }

    FakeHost file(String hostPath, String text) {
        try {
            var target = root.resolve("." + hostPath).normalize();
            Files.createDirectories(target.getParent());
            Files.writeString(target, text);
            return this;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /// A cgroup, by its name under the cgroup root, with `memory.current` and a `memory.stat` of the given pairs.
    FakeHost cgroup(String name, long current, Map<String, Long> stat) {
        file(HostPath.CGROUP_MEMORY_CURRENT.in(name).unwrap(), current + "\n");
        return file(HostPath.CGROUP_MEMORY_STAT.in(name).unwrap(), statText(stat));
    }

    /// A cgroup that is gone (systemd removed its unit): both files `cgroup` wrote are no longer there.
    FakeHost gone(String name) {
        try {
            Files.deleteIfExists(root.resolve("." + HostPath.CGROUP_MEMORY_CURRENT.in(name).unwrap()).normalize());
            Files.deleteIfExists(root.resolve("." + HostPath.CGROUP_MEMORY_STAT.in(name).unwrap()).normalize());
            return this;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /// A host file that cannot be read though it is there (a directory stands where the file should be): the read ends `Unreadable`.
    FakeHost unreadable(String hostPath) {
        try {
            var target = root.resolve("." + hostPath).normalize();
            Files.deleteIfExists(target);
            Files.createDirectories(target);
            return this;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /// The cap the kernel enforces on a cgroup (`memory.max`), written beside the files `cgroup` writes.
    FakeHost memoryMax(String name, long bytes) {
        return file(HostPath.CGROUP_MEMORY_MAX.in(name).unwrap(), bytes + "\n");
    }

    static String statText(Map<String, Long> stat) {
        var text = new StringBuilder();
        stat.forEach((key, value) -> text.append(key).append(' ').append(value).append('\n'));
        return text.toString();
    }

    /// The five fields the formula reads, in the kernel's key names, plus anything extra.
    static Map<String, Long> stat(long activeFile, long inactiveFile, long dirty, long writeback, long slabReclaimable) {
        var stat = new TreeMap<String, Long>();
        stat.put("anon", 111L);
        stat.put("file", 222L);
        stat.put("active_file", activeFile);
        stat.put("inactive_file", inactiveFile);
        stat.put("file_dirty", dirty);
        stat.put("file_writeback", writeback);
        stat.put("slab_reclaimable", slabReclaimable);
        return stat;
    }
}
