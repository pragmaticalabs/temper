package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;

import static org.pragmatica.lang.Result.success;

/// The statfs seam answering by path: the `st_dev` and the free bytes of each filesystem it was told about, the same `st_dev` 1 and
/// the default free bytes for a path it was not, a failure for a path whose device or free read it was told to fail, and a log of the
/// paths whose free bytes were read.
final class FakeDisk implements DiskProbe {
    private static final long DEFAULT_DEVICE = 1L;

    private final long defaultFree;
    private final Map<String, Long> devices = new HashMap<>();
    private final Map<String, Long> frees = new HashMap<>();
    private final Set<String> deviceFailures = new HashSet<>();
    private final Set<String> freeFailures = new HashSet<>();
    final List<String> freeReads = new ArrayList<>();

    private FakeDisk(long defaultFree) {
        this.defaultFree = defaultFree;
    }

    /// Every path is on one filesystem with `free` bytes free, until told otherwise.
    static FakeDisk uniform(long free) {
        return new FakeDisk(free);
    }

    /// The path is on filesystem `device` with `free` bytes free.
    FakeDisk filesystem(String path, long device, long free) {
        devices.put(path, device);
        frees.put(path, free);
        return this;
    }

    FakeDisk deviceFails(String path) {
        deviceFailures.add(path);
        return this;
    }

    FakeDisk freeFails(String path) {
        freeFailures.add(path);
        return this;
    }

    @Override
    public Result<Long> device(String path) {
        return deviceFailures.contains(path)
               ? Causes.cause("stat failed: " + path).<Long> result()
               : success(devices.getOrDefault(path, DEFAULT_DEVICE));
    }

    @Override
    public Result<Long> freeBytes(String path) {
        freeReads.add(path);
        return freeFailures.contains(path)
               ? Causes.cause("statvfs failed: " + path).<Long> result()
               : success(frees.getOrDefault(path, defaultFree));
    }
}
