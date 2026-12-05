package org.pragmatica.temper.v2.agent.seam;

/// The flags of the path table that production code never reads, so `HostPath` keeps them package-private (S-START-a: a member a test
/// needs is never public for the test). This fixture lives in the seam package of the test tree and hands them to the table tests.
public final class HostPathFlags {
    private HostPathFlags() {}

    public static boolean listed(HostPath entry) {
        return entry.listed();
    }

    public static boolean program(HostPath entry) {
        return entry.program();
    }

    public static boolean hasText(HostPath entry) {
        return entry.hasText();
    }

    public static boolean perPid(HostPath entry) {
        return entry.perPid();
    }

    public static boolean perCgroup(HostPath entry) {
        return entry.perCgroup();
    }

    public static boolean zfsOnly(HostPath entry) {
        return entry.zfsOnly();
    }
}
