package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;


/// The one table of host paths the agent reads (C-S2-HOSTREAD H1), each with the one `Grammar` its text is read against
/// (C-S2-PARSE). Every read, and every fixture standing in for one, takes its path from here and spells none of its own;
/// `HostReadGateTest` refuses a `/proc` or `/sys` literal anywhere else, and `PathTableHostIT` reads each entry on a real host.
///
/// A per-cgroup entry holds `%s` for the cgroup's name under `/sys/fs/cgroup` (`temper.slice`,
/// `temper.slice/temper-job-7.service`); `in` fills it. `in` takes names only: every `/`-separated component is a name (not
/// empty, not `.` or `..`, no NUL), so no name leaves the cgroup root; one leading `/` is the spelling `systemctl` gives a
/// cgroup and is read as the root's own. A per-process entry holds `%d` for a pid; `of` fills it. `path` is for the entries
/// that have neither. A `listed` entry is a directory the agent lists (`HostTree`) rather than a file it reads.
public enum HostPath {
    MEMINFO("/proc/meminfo", false, Grammar.MEMINFO),
    LOADAVG("/proc/loadavg", false, Grammar.LOADAVG),
    ROOT_MEMORY_STAT("/sys/fs/cgroup/memory.stat", false, Grammar.ROOT_MEMORY_STAT),
    ARC_MAX("/sys/module/zfs/parameters/zfs_arc_max", true, Grammar.ARC_MAX),
    ARCSTATS("/proc/spl/kstat/zfs/arcstats", true, Grammar.ARCSTATS),
    CGROUP_MEMORY_CURRENT("/sys/fs/cgroup/%s/memory.current", false, Grammar.MEMORY_CURRENT),
    CGROUP_MEMORY_STAT("/sys/fs/cgroup/%s/memory.stat", false, Grammar.CGROUP_MEMORY_STAT),
    CGROUP_MEMORY_PEAK("/sys/fs/cgroup/%s/memory.peak", false, Grammar.MEMORY_PEAK),
    CGROUP_MEMORY_MAX("/sys/fs/cgroup/%s/memory.max", false, Grammar.MEMORY_MAX),
    VMSTAT("/proc/vmstat", false, Grammar.VMSTAT),
    CGROUP_MEMORY_EVENTS("/sys/fs/cgroup/%s/memory.events", false, Grammar.MEMORY_EVENTS),
    CGROUP_MEMORY_EVENTS_LOCAL("/sys/fs/cgroup/%s/memory.events.local", false, Grammar.MEMORY_EVENTS_LOCAL),
    PROC_SELF_STATUS("/proc/self/status", false, Grammar.PROC_STATUS),
    PROC_STATUS("/proc/%d/status", false, Grammar.PROC_STATUS),
    PROC_CGROUP("/proc/%d/cgroup", false, Grammar.PROC_CGROUP),
    PROC_SELF_CGROUP("/proc/self/cgroup", false, Grammar.PROC_CGROUP),
    VM_MIN_FREE_KBYTES("/proc/sys/vm/min_free_kbytes", false, Grammar.MIN_FREE_KBYTES),
    VM_WATERMARK_SCALE_FACTOR("/proc/sys/vm/watermark_scale_factor", false, Grammar.WATERMARK_SCALE_FACTOR),
    CGROUP_EVENTS("/sys/fs/cgroup/%s/cgroup.events", false, Grammar.CGROUP_EVENTS),
    CGROUP_OOM_GROUP("/sys/fs/cgroup/%s/memory.oom.group", false, Grammar.OOM_GROUP),
    CGROUP_ROOT("/sys/fs/cgroup", false, Grammar.NO_TEXT, true),
    CGROUP_DIR("/sys/fs/cgroup/%s", false, Grammar.NO_TEXT, true),
    PROC_SELF_MOUNTINFO("/proc/self/mountinfo", false, Grammar.MOUNTINFO),
    ATQ("/usr/bin/atq", false, Grammar.NO_TEXT, false, true);
    /// A cgroup name: components of names, each not empty, not `.` or `..` and without NUL, after an optional leading `/`.
    private static final String CGROUP_NAME = "/?(?!\\.\\.?(?:/|\\z))[^/\\x00]+(?:/(?!\\.\\.?(?:/|\\z))[^/\\x00]+)*";
    private final String text;
    private final boolean zfsOnly;
    private final Grammar grammar;
    private final boolean listed;
    private final boolean program;
    HostPath(String text, boolean zfsOnly, Grammar grammar) {
        this(text, zfsOnly, grammar, false);
    }
    HostPath(String text, boolean zfsOnly, Grammar grammar, boolean listed) {
        this(text, zfsOnly, grammar, listed, false);
    }
    HostPath(String text, boolean zfsOnly, Grammar grammar, boolean listed, boolean program) {
        this.text = text;
        this.zfsOnly = zfsOnly;
        this.grammar = grammar;
        this.listed = listed;
        this.program = program;
    }
    /// The path of an entry that has no cgroup in it.
    public String path() {
        return text;
    }
    /// The cgroup root directory: listed (its children are every cgroup of the host), never read as a file, so it is not an entry.
    public static String cgroupRoot() {
        return CGROUP_ROOT.text;
    }
    /// The path of a per-cgroup entry, for the named cgroup; `Unreadable` for a name that is not a path of names under the
    /// cgroup root (`/../../etc`, an empty name, a `.` or `..` or empty component, a NUL), so nothing outside the root is
    /// reached through it.
    public Result<String> in(String cgroup) {
        return Verify.ensure(cgroup, Verify.Is::matches, CGROUP_NAME, HostPath::unnamed).map(this::filled);
    }
    /// The entry's path with the name in it, the doubled slash of a leading-slash name folded away.
    private String filled(String name) {
        return text.formatted(name)
                   .replace("//", "/");
    }
    private static Cause unnamed(String cgroup) {
        return Unreadable.unreadable(cgroup, "not a cgroup name: components of names under the cgroup root");
    }
    /// The path of a per-process entry, for the pid.
    public String of(long pid) {
        return text.replace("%d", Long.toString(pid));
    }
    /// The grammar every line of the entry's file is read against; `Grammar.NO_TEXT` for an entry that is not read as text.
    public Grammar grammar() {
        return grammar;
    }
    /// Whether the entry is a directory the agent lists, not a file it reads.
    boolean listed() {
        return listed;
    }
    /// Whether the entry is a program the agent runs by this path, asked about with `HostFiles.present` and never read as text.
    boolean program() {
        return program;
    }
    /// Whether the entry is a text file read against a grammar of its own: not a directory listed, not a program run.
    boolean hasText() {
        return ! grammar.equals(Grammar.NO_TEXT);
    }
    /// Whether the entry is per-process (`of`).
    boolean perPid() {
        return text.contains("%d");
    }
    /// Whether the entry is per-cgroup (`in`) rather than fixed (`path`).
    boolean perCgroup() {
        return text.contains("%s");
    }
    /// Whether the entry exists only on a host with the ZFS module: both are absent without it, both are required with it.
    boolean zfsOnly() {
        return zfsOnly;
    }
}
