/*
 * Copyright 2026 Pragmatica Labs. Licensed under the Apache License, Version 2.0.
 */
package org.pragmatica.soak;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

/// The soak's synthetic job (soak-design 2.1): sleeps `soak.ms`, then acts on `soak.outcome`.
///  - pass: returns.
///  - fail: one failing assertion, so mvn is non-zero and the record carries one failing testcase.
///  - child: starts `setsid sleep 3600` and binds a TCP listener, writes both to target/soak-child, then passes. The ticket's unit
///    must leave neither behind (the sockwatch row R13).
///  - oom: a child `tail /dev/zero` grows until the job's cgroup takes an OOM kill [guess: `tail` is on the job's PATH; a JVM
///    allocation would meet the heap limit first, which is not a cgroup OOM].
class SoakSleepTest {
    /// The listener IS the fixture, not a picked port: the soak harness reads its number from target/soak-child and expects it bound. A static field holds it for the JVM's life (a local
    /// would be unreachable when `child()` returns, and the collector's cleaner could close the socket and free the port under the harness). `PortPickGuardArchTest` names this file as
    /// the one allowed `new ServerSocket(0`, and checks the field is still static.
    private static ServerSocket held;

    @Test
    void sleepsThenActs() throws Exception {
        Thread.sleep(Long.parseLong(System.getProperty("soak.ms", "0")));
        switch (System.getProperty("soak.outcome", "pass")) {
            case "pass" -> {}
            case "fail" -> fail("soak outcome fail");
            case "child" -> child();
            case "oom" -> new ProcessBuilder("tail", "/dev/zero").start().waitFor();
            default -> fail("unknown soak.outcome");
        }
    }

    private static void child() throws IOException {
        var sleeper = new ProcessBuilder("setsid", "sleep", "3600").start();
        held = new ServerSocket(0);

        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target", "soak-child"), sleeper.pid() + " " + held.getLocalPort() + "\n");
    }
}
