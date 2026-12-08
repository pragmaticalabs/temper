package org.pragmatica.temper.v2.ops.soak;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `soak-sample` (soak-design 3): the 10 s and 60 s collectors over a fixture /proc and cgroup tree, and the psql `\watch` relay that writes
/// `raw/polls.tsv`. The fixture is Linux's own file formats, so the parse is checked against what the kernel writes, not against our reader.
class SoakSampleTest {
    static final Path SAMPLE = SoakFixture.script("soak-sample");

    @TempDir
    Path dir;

    private void proc(Path proc, int pid, int utime, int stime, int syscr) throws IOException {
        var p = Files.createDirectories(proc.resolve(Integer.toString(pid)).resolve("fd"));

        Files.writeString(proc.resolve(Integer.toString(pid)).resolve("stat"),
                          pid + " (java) S 1 " + pid + " " + pid + " 0 -1 4194560 100 0 0 0 " + utime + " " + stime + " 0 0 20 0 7 0 12345 1000000 25000 18446744073709551615\n");
        Files.writeString(proc.resolve(Integer.toString(pid)).resolve("status"), "Name:\tjava\nVmHWM:\t  150000 kB\nVmRSS:\t  123456 kB\nThreads:\t7\n");
        Files.writeString(proc.resolve(Integer.toString(pid)).resolve("io"),
                          "rchar: 5555\nwchar: 1\nsyscr: " + syscr + "\nsyscw: 44\nread_bytes: 0\nwrite_bytes: 0\ncancelled_write_bytes: 0\n");
        for (var fd : List.of("0", "1", "2")) {
            Files.writeString(p.resolve(fd), "");
        }
    }

    private void host(Path proc, int user, int sys, int idle) throws IOException {
        Files.writeString(proc.resolve("stat"), "cpu  " + user + " 0 " + sys + " " + idle + " 20 0 0 0 0 0\ncpu0 1 0 1 1 0 0 0 0 0 0\n");
        Files.writeString(proc.resolve("loadavg"), "1.25 0.50 0.25 1/100 999\n");
        Files.writeString(proc.resolve("meminfo"), "MemTotal:       16000000 kB\nMemAvailable:   12345678 kB\n");
        var psi = Files.createDirectories(proc.resolve("pressure"));

        for (var n : List.of("cpu", "io", "memory")) {
            Files.writeString(psi.resolve(n), "some avg10=1.50 avg60=0.50 avg300=0.10 total=12345\n");
        }
    }

    private void cgroup(Path root, String name, int oomKill) throws IOException {
        var c = Files.createDirectories(root.resolve(name));

        Files.writeString(c.resolve("memory.current"), "100\n");
        Files.writeString(c.resolve("memory.peak"), "200\n");
        Files.writeString(c.resolve("memory.events"), "low 0\nhigh 3\nmax 4\noom 5\noom_kill " + oomKill + "\n");
        Files.writeString(c.resolve("cpu.stat"), "usage_usec 999\nuser_usec 500\nsystem_usec 499\n");
    }

    private SoakFixture.Result sample(Path raw, long now, Map<String, String> env, String... extra) throws Exception {
        var args = new java.util.ArrayList<>(List.of("--raw", raw.toString(), "--once", "--now", Long.toString(now), "--proc", dir.resolve("proc").toString(),
                                                      "--cgroup", dir.resolve("cg").toString(), "--cg", "temper-agent.service=temper-agent.service",
                                                      "--cg", "temperd.service=temperd.service", "--cg", "temper.slice=temper.slice",
                                                      "--agent-pid", "4242", "--temperd-pid", "777", "--pg-pid", "888", "--tickets", dir.resolve("tickets").toString(),
                                                      "--watch", dir.resolve("watch.tsv").toString(), "--disk-path", dir.toString()));

        args.addAll(List.of(extra));
        return SoakFixture.py(SAMPLE, env, null, args.toArray(String[]::new));
    }

    private Path fixture() throws IOException {
        var proc = Files.createDirectories(dir.resolve("proc"));
        var cg = Files.createDirectories(dir.resolve("cg"));

        proc(proc, 4242, 11, 22, 333);
        proc(proc, 777, 1, 2, 3);
        proc(proc, 888, 4, 5, 6);
        host(proc, 100, 50, 800);
        cgroup(cg, "temper-agent.service", 2);
        cgroup(cg, "temperd.service", 0);
        cgroup(cg, "temper.slice", 3);
        var tickets = Files.createDirectories(dir.resolve("tickets"));

        Files.createDirectory(tickets.resolve("aaaaaaaaaaaa"));
        Files.createDirectory(tickets.resolve("bbbbbbbbbbbb"));
        Files.createDirectory(tickets.resolve("cccccccccccc"));
        Files.writeString(dir.resolve("watch.tsv"), "aaaaaaaaaaaa\tpast-limit\nzzzzzzzzzzzz\tpast-limit\nbbbbbbbbbbbb\tyoung\n");
        return Files.createDirectories(dir.resolve("raw"));
    }

    @Test
    void theScriptIsInTheRepoAndExecutable() {
        assertThat(SAMPLE).isRegularFile();
        assertThat(SAMPLE.toFile().canExecute()).isTrue();
    }

    @Test
    void oneTickWritesTheProcessCgroupHostTicketAndGoneRowsInTheRawFormats() throws Exception {
        var raw = fixture();
        var r = sample(raw, 1000, Map.of(), "--with-60");

        assertThat(r.rc()).as(r.err()).isZero();
        var procRows = Files.readAllLines(raw.resolve("proc-10s.tsv"));

        assertThat(procRows).hasSize(3);
        // t proc pid rss_kb hwm_kb threads fds utime stime syscr syscw rchar
        assertThat(procRows.getFirst()).isEqualTo("1000\tagent\t4242\t123456\t150000\t7\t3\t11\t22\t333\t44\t5555");
        assertThat(procRows.get(1)).startsWith("1000\ttemperd\t777\t");
        assertThat(procRows.get(2)).startsWith("1000\tpg\t888\t");
        var cgRows = Files.readAllLines(raw.resolve("cg-10s.tsv"));

        // t cgroup current peak high max oom oom_kill usec
        assertThat(cgRows).contains("1000\ttemper-agent.service\t100\t200\t3\t4\t5\t2\t999").hasSize(3);
        assertThat(Files.readAllLines(raw.resolve("tickets-60s.tsv"))).containsExactly("1000\t3");
        // t id class present: a path that was never there reads present 0
        assertThat(Files.readAllLines(raw.resolve("gone-10s.tsv"))).containsExactlyInAnyOrder("1000\taaaaaaaaaaaa\tpast-limit\t1", "1000\tzzzzzzzzzzzz\tpast-limit\t0", "1000\tbbbbbbbbbbbb\tyoung\t1");
        var disk = Files.readAllLines(raw.resolve("disk-60s.tsv")).getFirst().split("\t");

        assertThat(disk).hasSize(3);
        assertThat(Double.parseDouble(disk[1])).isBetween(0.0, 100.0);
    }

    @Test
    void theHostRowCarriesJiffyDeltasBetweenTwoTicksAndTheLoadMemoryAndPsi() throws Exception {
        var raw = fixture();

        assertThat(sample(raw, 1000, Map.of()).rc()).isZero();
        host(dir.resolve("proc"), 110, 70, 900);
        assertThat(sample(raw, 1010, Map.of()).rc()).isZero();
        var rows = Files.readAllLines(raw.resolve("host-10s.tsv"));

        // t us sy io idle load1 memavail_kb psi_cpu psi_io psi_mem   (us includes nice; io = iowait; deltas against the previous tick)
        assertThat(rows.getLast()).isEqualTo("1010\t10\t20\t0\t100\t1.25\t12345678\t1.50\t1.50\t1.50");
        assertThat(rows.getFirst()).startsWith("1000\t0\t0\t0\t0\t");
    }

    @Test
    void theSixtySecondCollectorsRunJcmdAndDockerWhenAsked() throws Exception {
        var raw = fixture();
        var bin = Files.createDirectory(dir.resolve("bin"));

        Files.writeString(bin.resolve("jcmd"), "#!/bin/sh\necho \"heap pid=$1 $2\"\n");
        Files.writeString(bin.resolve("docker"), "#!/bin/sh\nprintf 'temper2-pg\\t1.5%%\\t300MiB / 4GiB\\n'\n");
        assertThat(bin.resolve("jcmd").toFile().setExecutable(true)).isTrue();
        assertThat(bin.resolve("docker").toFile().setExecutable(true)).isTrue();
        var r = sample(raw, 1000, Map.of("PATH", bin + ":/usr/bin:/bin"), "--with-60", "--jcmd-pid", "4242", "--docker", "temper2-pg");

        assertThat(r.rc()).as(r.err()).isZero();
        assertThat(raw.resolve("jvm-60s.txt")).content().contains("1000").contains("heap pid=4242 GC.heap_info");
        assertThat(Files.readAllLines(raw.resolve("pg-60s.tsv")).getFirst()).startsWith("1000\ttemper2-pg\t1.5%");
    }

    /// F1 (C-V270-R1): a sample from a dead or unreadable subject is VOID, never a value. Zeros for a dead pid read as "rss 0, no oom",
    /// which R2/R4 then pass. The tick records the void in `void.tsv` (t subject detail) and writes NO value row for that subject.
    @Test
    void aDeadProcessIsAVoidRowAndNeverAValueRow() throws Exception {
        var raw = fixture();
        var r = SoakFixture.py(SAMPLE, Map.of(), null, "--raw", raw.toString(), "--once", "--now", "1000", "--proc", dir.resolve("proc").toString(), "--cgroup",
                               dir.resolve("cg").toString(), "--agent-pid", "999999", "--tickets", dir.resolve("tickets").toString(), "--disk-path", dir.toString());

        assertThat(r.rc()).as(r.err()).isZero();
        assertThat(raw.resolve("proc-10s.tsv")).doesNotExist();
        assertThat(raw.resolve("void.tsv")).as("the void row is recorded").exists();
        assertThat(Files.readAllLines(raw.resolve("void.tsv"))).containsExactly("1000\tproc:agent\t999999");
    }

    @Test
    void anUnreadableCgroupIsAVoidRowAndNeverAValueRow() throws Exception {
        var raw = fixture();
        var r = sample(raw, 1000, Map.of(), "--cg", "gone.service=gone.service");

        assertThat(r.rc()).as(r.err()).isZero();
        assertThat(raw.resolve("void.tsv")).as("the void row is recorded").exists();
        assertThat(Files.readAllLines(raw.resolve("void.tsv"))).containsExactly("1000\tcg:gone.service\tgone.service");
        assertThat(Files.readAllLines(raw.resolve("cg-10s.tsv"))).noneMatch(l -> l.contains("gone.service")).hasSize(3);
    }

    @Test
    void anUnreadableHostStatIsAVoidHostRow() throws Exception {
        var raw = fixture();

        Files.delete(dir.resolve("proc").resolve("stat"));
        var r = sample(raw, 1000, Map.of());

        assertThat(r.rc()).as(r.err()).isZero();
        assertThat(raw.resolve("void.tsv")).as("the void row is recorded").exists();
        assertThat(Files.readAllLines(raw.resolve("void.tsv"))).containsExactly("1000\thost\t" + dir.resolve("proc"));
        assertThat(raw.resolve("host-10s.tsv")).doesNotExist();
    }

    @Test
    void aReadableSubjectLeavesNoVoidFile() throws Exception {
        var raw = fixture();

        assertThat(sample(raw, 1000, Map.of()).rc()).isZero();
        assertThat(raw.resolve("void.tsv")).doesNotExist();
    }

    /// End to end: the failure input `--agent-pid 999999`, sampled into a passing raw set, makes the verdict refuse (R2 and R4 FAIL, VOID).
    @Test
    void aDeadAgentPidSampledIntoAPassingSetMakesTheVerdictRefuse() throws Exception {
        var set = SoakFixture.rawSet(dir.resolve("set"), "");
        var s = SoakFixture.py(SAMPLE, Map.of(), null, "--raw", set.toString(), "--once", "--now", "1000100", "--proc", dir.toString(), "--agent-pid", "999999");
        var v = SoakFixture.py(SoakVerdictTest.VERDICT, "--raw", set.toString());

        assertThat(s.rc()).as(s.err()).isZero();
        assertThat(v.out().lines().filter(l -> l.startsWith("R2 ") || l.startsWith("R4 "))).hasSize(2).allMatch(l -> l.contains(" FAIL ") && l.contains("VOID"));
        assertThat(v.out()).contains("VERDICT FAIL");
        assertThat(v.rc()).isEqualTo(1);
    }

    @Test
    void pollsRelaysThePsqlWatchLinesAndKeepsOneRowPerDistinctAnswerSeq() throws Exception {
        var raw = Files.createDirectory(dir.resolve("raw"));
        var psql = dir.resolve("psql");

        Files.writeString(psql, "#!/bin/sh\ncat > /dev/null\nprintf '1\\t100.5\\n2\\t105.7\\n2\\t105.7\\n3\\t111.0\\n'\n");
        assertThat(psql.toFile().setExecutable(true)).isTrue();
        var r = SoakFixture.py(SAMPLE, Map.of(), null, "polls", "--raw", raw.toString(), "--psql", psql.toString());

        assertThat(r.rc()).as(r.err()).isZero();
        var rows = Files.readAllLines(raw.resolve("polls.tsv")).stream().map(l -> l.split("\t")).toList();

        // t answer_seq last_poll
        assertThat(rows).hasSize(3);
        assertThat(rows.stream().map(c -> c[1]).toList()).containsExactly("1", "2", "3");
        assertThat(rows.stream().map(c -> c[2]).toList()).containsExactly("100.5", "105.7", "111.0");
        assertThat(Double.parseDouble(rows.getFirst()[0])).isGreaterThan(1.7e9);
    }
}
