package org.pragmatica.temper.v2.agent.seam;

/// The one table of host paths the agent reads (C-S2-HOSTREAD H1). Every read, and every fixture standing in for one, takes
/// its path from here and spells none of its own; `HostReadGateTest` refuses a `/proc` or `/sys` literal anywhere else, and
/// `PathTableHostIT` reads each entry on a real host.
///
/// A per-cgroup entry holds `%s` for the cgroup's name under `/sys/fs/cgroup` (`temper.slice`,
/// `temper.slice/temper-job-7.service`); `in` fills it, `path` is for the entries that have none.
public enum HostPath {
    MEMINFO("/proc/meminfo", false),
    ROOT_MEMORY_STAT("/sys/fs/cgroup/memory.stat", false),
    ARC_MAX("/sys/module/zfs/parameters/zfs_arc_max", true),
    ARCSTATS("/sys/module/zfs/kstat/arcstats", true),
    CGROUP_MEMORY_CURRENT("/sys/fs/cgroup/%s/memory.current", false),
    CGROUP_MEMORY_STAT("/sys/fs/cgroup/%s/memory.stat", false),
    CGROUP_MEMORY_MAX("/sys/fs/cgroup/%s/memory.max", false);
    private final String text;
    private final boolean zfsOnly;

    HostPath(String text, boolean zfsOnly) {
        this.text = text;
        this.zfsOnly = zfsOnly;
    }

    /// The path of an entry that has no cgroup in it.
    public String path() {
        return text;
    }

    /// The path of a per-cgroup entry, for the named cgroup.
    public String in(String cgroup) {
        return text.formatted(cgroup);
    }

    /// Whether the entry is per-cgroup (`in`) rather than fixed (`path`).
    public boolean perCgroup() {
        return text.contains("%s");
    }

    /// Whether the entry exists only on a host with the ZFS module: both are absent without it, both are required with it.
    public boolean zfsOnly() {
        return zfsOnly;
    }
}
