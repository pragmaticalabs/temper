package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.WriteRoots;
import org.pragmatica.temper.v2.agent.adapter.DockerRoot;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.guard.GuardTerms;
import org.pragmatica.temper.v2.agent.guard.Guards;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostPath;

/// Fake meminfo, root memory.stat and ARC files for the guard tests. All sizes in kB unless the name says bytes.
final class GuardFixture {
    static final long ARC_CAP = 8_192_000;
    static final long DISK_FLOOR = 10_000;
    static final String WORKSPACE = "/work";
    static final String STATE = "/state";
    static final String DOCKER = DockerRoot.PATH;
    static final String TMP = WriteRoots.JOB_TEMP;
    static final List<String> EXTRA_ROOTS = WriteRoots.roots(STATE);
    static final DiskProbe PLENTY = FakeDisk.uniform(50_000L);

    private GuardFixture() {}

    /// No ZFS: meminfo `MemTotal` 100000 kB, the given `MemFree` and `KReclaimable`; the root cgroup holds 56000 kB
    /// (anon 30000 + file 20000 + kernel 5000 + sock 1000) and 1000 kB of charged reclaimable slab.
    static FakeHost host(Path root, long memFreeKb, long kReclaimableKb) {
        return FakeHost.under(root)
                       .file(HostPath.MEMINFO.path(),
                             "MemTotal:       100000 kB\nMemFree:        " + memFreeKb + " kB\nMemAvailable:   1 kB\nKReclaimable:   "
                             + kReclaimableKb + " kB\nHugePages_Total:       0\n")
                       .file(HostPath.ROOT_MEMORY_STAT.path(),
                             "anon 30720000\nfile 20480000\nkernel 5120000\nsock 1024000\nslab_reclaimable 1024000\nshmem 77\n");
    }

    /// A host whose pinned uncharged is `targetKb` kB with no ARC and no uncharged reclaimable (overlap `some(0)`).
    static FakeHost pinnedUncharged(Path root, long targetKb) {
        return host(root, 44_000 - targetKb, 1000);
    }

    static FakeHost zfs(FakeHost host, String param, long sizeBytes) {
        return host.file(HostPath.ARC_MAX.path(), param + "\n")
                   .file(HostPath.ARCSTATS.path(),
                         "13 1 0x01 123 33456 1234 5678\nname                            type data\nhits                            4    1000\n"
                         + "size                            4    " + sizeBytes + "\nc_max                           4    9\n");
    }

    static GuardTerms terms(long reserve, Option<Long> overlap) {
        return GuardTerms.guardTerms(ARC_CAP, reserve, overlap, DISK_FLOOR, WORKSPACE, EXTRA_ROOTS).unwrap();
    }

    static Result<GuardReading> read(FakeHost host, GuardTerms terms, DiskProbe disk) {
        return Guards.read(host.files(), disk, terms);
    }

    static GuardReading readOk(FakeHost host, GuardTerms terms) {
        return read(host, terms, PLENTY).unwrap();
    }
}
